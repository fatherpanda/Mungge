package com.fnthero.manhwacloud.cache;

import com.fnthero.manhwacloud.archive.ArchiveLimits;
import com.fnthero.manhwacloud.archive.ArchiveReaderFactory;
import com.fnthero.manhwacloud.archive.ThumbnailGenerator;
import com.fnthero.manhwacloud.config.AppProperties;
import com.fnthero.manhwacloud.domain.ChapterEntity;
import com.fnthero.manhwacloud.domain.ChapterPageEntity;
import com.fnthero.manhwacloud.domain.ChapterPageRepository;
import com.fnthero.manhwacloud.domain.ChapterThumbnailBundleEntity;
import com.fnthero.manhwacloud.domain.ChapterThumbnailBundleRepository;
import com.fnthero.manhwacloud.gdrive.GDriveEncryptedStorageProvider;
import com.fnthero.manhwacloud.storage.StorageLocation;
import com.fnthero.manhwacloud.storage.StorageType;
import com.fnthero.manhwacloud.storage.UploadMetadata;
import com.fnthero.manhwacloud.storage.UploadResult;
import com.google.common.util.concurrent.Striped;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.concurrent.locks.Lock;
import java.util.stream.Collectors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

@Slf4j
@Service
public class PageThumbnailService {

    private static final String BUNDLE_FILENAME = "bundle.zip";
    private static final String PREVIEW_SUFFIX = ".thumb";
    private static final long MAX_PREVIEW_BYTES = 8L * 1024 * 1024;

    private final ChapterCacheResolver cacheResolver;
    private final ChapterPageRepository pageRepository;
    private final ChapterThumbnailBundleRepository bundleRepository;
    private final ArchiveReaderFactory archiveReaders;
    private final ThumbnailGenerator generator;
    private final GDriveEncryptedStorageProvider drive;
    private final Path thumbnailRoot;
    private final Striped<Lock> locks = Striped.lock(128);

    public PageThumbnailService(
            ChapterCacheResolver cacheResolver,
            ChapterPageRepository pageRepository,
            ChapterThumbnailBundleRepository bundleRepository,
            ArchiveReaderFactory archiveReaders,
            ThumbnailGenerator generator,
            GDriveEncryptedStorageProvider drive,
            AppProperties properties
    ) {
        this.cacheResolver = cacheResolver;
        this.pageRepository = pageRepository;
        this.bundleRepository = bundleRepository;
        this.archiveReaders = archiveReaders;
        this.generator = generator;
        this.drive = drive;
        this.thumbnailRoot = properties.thumbnailsDir().resolve("pages");
    }

    /** Called while the page's archive is held by the chapter cache. */
    public void saveFromPage(ChapterPageEntity page, byte[] pageImage) {
        if (page.isThumbnailGenerated()) {
            return;
        }
        Lock lock = locks.get(page.getChapterId());
        lock.lock();
        try {
            writePreview(page, output -> output.write(pageImage));
        } catch (IOException | RuntimeException e) {
            log.debug("Cannot generate preview for chapter {} page {}", page.getChapterId(), page.getPageNumber(), e);
        } finally {
            lock.unlock();
        }
    }

    public byte[] readOrGenerate(ChapterPageEntity page) throws IOException {
        long chapterId = page.getChapterId();
        Lock lock = locks.get(chapterId);
        lock.lock();
        try {
            Path loose = previewPath(page);
            if (Files.isRegularFile(loose)) {
                markGenerated(page);
                return Files.readAllBytes(loose);
            }
            if (page.isThumbnailGenerated()) {
                byte[] saved = readArchivedPreview(page);
                if (saved != null) {
                    return saved;
                }
            }
        } finally {
            lock.unlock();
        }

        // Always acquire the chapter cache lock before the thumbnail lock when both are needed.
        return cacheResolver.withCachedChapter(chapterId, archive -> {
            if (!pageRepository.existsById(page.getId())) {
                throw new org.springframework.web.server.ResponseStatusException(
                        org.springframework.http.HttpStatus.CONFLICT, "The chapter archive has changed");
            }
            lock.lock();
            try {
                writePreview(page, output -> archiveReaders.getReader(archive).extractEntry(archive, page.getEntryName(), output));
                return Files.readAllBytes(previewPath(page));
            } finally {
                lock.unlock();
            }
        });
    }

    /** Uploads only the thumbnails accumulated locally and merges them with any previous bundle. */
    public void archiveBeforeEviction(ChapterEntity chapter) throws IOException {
        long chapterId = chapter.getId();
        Lock lock = locks.get(chapterId);
        lock.lock();
        try {
            Path directory = chapterDirectory(chapterId);
            if (!Files.isDirectory(directory)) {
                return;
            }
            List<Path> loose;
            try (var paths = Files.list(directory)) {
                loose = paths.filter(path -> path.getFileName().toString().matches("[0-9]+\\.thumb"))
                        .filter(Files::isRegularFile)
                        .toList();
            }
            Path previous = directory.resolve(BUNDLE_FILENAME);
            if (!loose.isEmpty()) {
                // A preview file can survive a process exit before its database update commits.
                var pageIds = loose.stream().map(path -> {
                    String name = path.getFileName().toString();
                    return Long.parseLong(name.substring(0, name.length() - PREVIEW_SUFFIX.length()));
                }).toList();
                pageRepository.markThumbnailsGenerated(chapterId, pageIds);
                ChapterThumbnailBundleEntity bundle = bundleRepository.findById(chapterId).orElse(null);
                Path merged = Files.createTempFile(directory, "merge-", ".tmp");
                try {
                    Path base = bundle == null ? null : restoreBundle(bundle);
                    mergeBundle(base, loose, merged);
                    if (bundle == null) {
                        uploadFirstBundle(chapter, merged);
                    } else {
                        drive.replace(merged, location(bundle));
                    }
                    // If removing a local file fails after upload, retrying merges by entry name.
                    Files.deleteIfExists(previous);
                    for (Path file : loose) {
                        Files.deleteIfExists(file);
                    }
                } finally {
                    Files.deleteIfExists(merged);
                }
            } else {
                Files.deleteIfExists(previous);
            }
        } finally {
            lock.unlock();
        }
    }

    public void evictRestoredBundles(Instant cutoff) {
        if (!Files.isDirectory(thumbnailRoot)) {
            return;
        }
        try (var directories = Files.list(thumbnailRoot)) {
            directories.filter(Files::isDirectory)
                    .filter(directory -> directory.getFileName().toString().matches("[0-9]{1,18}"))
                    .forEach(directory -> {
                        long chapterId = Long.parseLong(directory.getFileName().toString());
                        Lock lock = locks.get(chapterId);
                        if (!lock.tryLock()) {
                            return;
                        }
                        try {
                            Path bundle = directory.resolve(BUNDLE_FILENAME);
                            if (Files.isRegularFile(bundle)
                                    && Files.getLastModifiedTime(bundle).toInstant().isBefore(cutoff)) {
                                Files.delete(bundle);
                            }
                        } catch (IOException e) {
                            log.debug("Cannot evict restored preview bundle for chapter {}", chapterId, e);
                        } finally {
                            lock.unlock();
                        }
                    });
        } catch (IOException e) {
            log.debug("Cannot list restored preview bundles", e);
        }
    }

    public void deleteChapterPreviews(long chapterId, boolean deleteRemote) {
        Lock lock = locks.get(chapterId);
        lock.lock();
        try {
            if (deleteRemote) {
                bundleRepository.findById(chapterId).ifPresent(bundle -> {
                    try {
                        drive.delete(location(bundle));
                    } catch (IOException | RuntimeException e) {
                        log.warn("Cannot delete Drive preview bundle for chapter {}", chapterId, e);
                    }
                    bundleRepository.delete(bundle);
                });
            }
            Path directory = chapterDirectory(chapterId);
            if (Files.isDirectory(directory)) {
                try (var files = Files.list(directory)) {
                    for (Path file : files.toList()) {
                        Files.deleteIfExists(file);
                    }
                }
                Files.deleteIfExists(directory);
            }
        } catch (IOException e) {
            log.warn("Cannot delete local previews for chapter {}", chapterId, e);
        } finally {
            lock.unlock();
        }
    }

    private void writePreview(ChapterPageEntity page, PageSource pageSource) throws IOException {
        Path preview = previewPath(page);
        if (!Files.isRegularFile(preview)) {
            Path source = Files.createTempFile("manhwa-page-preview-", ".img");
            try {
                try (OutputStream output = Files.newOutputStream(source)) {
                    pageSource.writeTo(output);
                }
                generator.generatePagePreview(source, preview, page.getEntryName());
            } finally {
                Files.deleteIfExists(source);
            }
        }
        markGenerated(page);
    }

    private void markGenerated(ChapterPageEntity page) {
        if (!page.isThumbnailGenerated()) {
            pageRepository.markThumbnailGenerated(page.getId());
            page.setThumbnailGenerated(true);
        }
    }

    private byte[] readArchivedPreview(ChapterPageEntity page) {
        long chapterId = page.getChapterId();
        ChapterThumbnailBundleEntity bundle = bundleRepository.findById(chapterId).orElse(null);
        if (bundle == null) {
            return null;
        }
        try {
            Path restored = restoreBundle(bundle);
            try (ZipFile archive = new ZipFile(restored.toFile())) {
                ZipEntry entry = archive.getEntry(previewFilename(page));
                if (entry == null) {
                    return null;
                }
                try (InputStream input = archive.getInputStream(entry)) {
                    ByteArrayOutputStream output = new ByteArrayOutputStream();
                    ArchiveLimits.copyWithLimit(input, output, MAX_PREVIEW_BYTES);
                    Files.setLastModifiedTime(restored, FileTime.from(Instant.now()));
                    return output.toByteArray();
                }
            }
        } catch (IOException | RuntimeException e) {
            log.debug("Cannot read archived preview for chapter {} page {}", chapterId, page.getPageNumber(), e);
            return null;
        }
    }

    private Path restoreBundle(ChapterThumbnailBundleEntity bundle) throws IOException {
        Path directory = chapterDirectory(bundle.getChapterId());
        Path restored = directory.resolve(BUNDLE_FILENAME);
        if (!Files.isRegularFile(restored)) {
            Files.createDirectories(directory);
            Path temp = Files.createTempFile(directory, "restore-", ".tmp");
            try {
                drive.downloadTo(location(bundle), temp);
                try (ZipFile archive = new ZipFile(temp.toFile())) {
                    if (archive.size() > ArchiveLimits.MAX_PAGES) {
                        throw new IOException("Thumbnail bundle exceeds maximum page count");
                    }
                }
                try {
                    Files.move(temp, restored, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                } catch (AtomicMoveNotSupportedException e) {
                    Files.move(temp, restored, StandardCopyOption.REPLACE_EXISTING);
                }
            } finally {
                Files.deleteIfExists(temp);
            }
        }
        return restored;
    }

    private void uploadFirstBundle(ChapterEntity chapter, Path bundle) throws IOException {
        UploadMetadata metadata = new UploadMetadata(chapter.getLibraryId(), "page-thumbnails.zip", null);
        UploadResult result = drive.upload(bundle, metadata);
        ChapterThumbnailBundleEntity saved = new ChapterThumbnailBundleEntity(
                chapter.getId(), result.gdriveFileId(), result.encryptedName(), result.keyId()
        );
        try {
            bundleRepository.saveAndFlush(saved);
        } catch (RuntimeException e) {
            try {
                drive.delete(location(saved));
            } catch (IOException | RuntimeException cleanup) {
                e.addSuppressed(cleanup);
            }
            throw e;
        }
    }

    private static void mergeBundle(Path previous, List<Path> loose, Path merged) throws IOException {
        Set<String> replacements = loose.stream()
                .map(path -> path.getFileName().toString())
                .collect(Collectors.toSet());
        try (ZipOutputStream output = new ZipOutputStream(Files.newOutputStream(merged))) {
            if (previous != null) {
                try (ZipFile archive = new ZipFile(previous.toFile())) {
                    var entries = archive.entries();
                    while (entries.hasMoreElements()) {
                        ZipEntry entry = entries.nextElement();
                        if (!replacements.contains(entry.getName())) {
                            try (InputStream input = archive.getInputStream(entry)) {
                                copyPreview(output, entry.getName(), input);
                            }
                        }
                    }
                }
            }
            for (Path file : loose) {
                try (InputStream input = Files.newInputStream(file)) {
                    copyPreview(output, file.getFileName().toString(), input);
                }
            }
        }
    }

    private static void copyPreview(ZipOutputStream output, String name, InputStream input) throws IOException {
        output.putNextEntry(new ZipEntry(name));
        ArchiveLimits.copyWithLimit(input, output, MAX_PREVIEW_BYTES);
        output.closeEntry();
    }

    private Path chapterDirectory(long chapterId) {
        return thumbnailRoot.resolve(Long.toString(chapterId));
    }

    private Path previewPath(ChapterPageEntity page) {
        return chapterDirectory(page.getChapterId()).resolve(previewFilename(page));
    }

    private static String previewFilename(ChapterPageEntity page) {
        return page.getId() + PREVIEW_SUFFIX;
    }

    private static StorageLocation location(ChapterThumbnailBundleEntity bundle) {
        return new StorageLocation(
                StorageType.GDRIVE_ENC, null, bundle.getGdriveFileId(), bundle.getEncryptedName(), bundle.getKeyId(), null
        );
    }

    @FunctionalInterface
    private interface PageSource {
        void writeTo(OutputStream output) throws IOException;
    }
}
