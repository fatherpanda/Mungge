package com.fnthero.manhwacloud.ingest;

import com.fnthero.manhwacloud.archive.ThumbnailGenerator;
import com.fnthero.manhwacloud.cache.ChapterCacheResolver;
import com.fnthero.manhwacloud.config.AppProperties;
import com.fnthero.manhwacloud.domain.ChapterCoverFileEntity;
import com.fnthero.manhwacloud.domain.ChapterCoverFileRepository;
import com.fnthero.manhwacloud.domain.ChapterEntity;
import com.fnthero.manhwacloud.domain.ChapterRepository;
import com.fnthero.manhwacloud.domain.SeriesRepository;
import com.fnthero.manhwacloud.domain.VolumeRepository;
import com.fnthero.manhwacloud.storage.StorageLocation;
import com.fnthero.manhwacloud.storage.StorageProviderRegistry;
import com.fnthero.manhwacloud.storage.StorageType;
import com.fnthero.manhwacloud.storage.UploadMetadata;
import com.google.common.util.concurrent.Striped;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.locks.Lock;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class ChapterCoverFileService {

    private static final Logger log = LoggerFactory.getLogger(ChapterCoverFileService.class);
    private static final List<String> SUFFIXES = List.of(".cover.jpg", ".cover.jpeg", ".cover.png");

    private final AppProperties properties;
    private final ThumbnailGenerator thumbnails;
    private final StorageProviderRegistry storage;
    private final ChapterCoverFileRepository covers;
    private final ChapterRepository chapters;
    private final SeriesRepository series;
    private final VolumeRepository volumes;
    private final ObjectProvider<ChapterCacheResolver> cacheResolver;
    private final TransactionTemplate transactions;
    private final Striped<Lock> locks = Striped.lock(128);

    public ChapterCoverFileService(AppProperties properties, ThumbnailGenerator thumbnails,
            StorageProviderRegistry storage, ChapterCoverFileRepository covers, ChapterRepository chapters,
            SeriesRepository series, VolumeRepository volumes, ObjectProvider<ChapterCacheResolver> cacheResolver,
            PlatformTransactionManager transactionManager) {
        this.properties = properties;
        this.thumbnails = thumbnails;
        this.storage = storage;
        this.covers = covers;
        this.chapters = chapters;
        this.series = series;
        this.volumes = volumes;
        this.cacheResolver = cacheResolver;
        this.transactions = new TransactionTemplate(transactionManager);
    }

    public boolean capture(long chapterId, long libraryId, Path sourceArchive) throws IOException {
        for (String suffix : SUFFIXES) {
            Path source = beside(sourceArchive, suffix);
            if (Files.isRegularFile(source, LinkOption.NOFOLLOW_LINKS)) {
                Lock chapterLock = cacheResolver.getObject().getChapterLock(chapterId).writeLock();
                chapterLock.lock();
                try {
                    capture(chapterId, libraryId, source, suffix);
                    return true;
                } finally {
                    chapterLock.unlock();
                }
            }
        }
        return false;
    }

    private void capture(long chapterId, long libraryId, Path source, String suffix) throws IOException {
        Lock lock = locks.get(chapterId);
        lock.lock();
        try {
            String checksum = IngestWorkerService.computeSha256(source);
            ChapterCoverFileEntity cover = covers.findById(chapterId).orElseGet(ChapterCoverFileEntity::new);
            String previousLocalPath = cover.getLocalPath();
            if (checksum.equals(cover.getChecksum()) && suffix.equals(cover.getSuffix())
                    && Files.isRegularFile(localPath(cover))) {
                ensureThumbnail(cover, localPath(cover));
                return;
            }

            var uploaded = storage.getProvider(StorageType.LOCAL).upload(source,
                    new UploadMetadata(libraryId, source.getFileName().toString(), checksum));
            StorageLocation savedLocation = StorageLocation.local(uploaded.localPath());
            Path savedFile = properties.localStorageDir().resolve(uploaded.localPath());
            String thumbnailPath = "lib-" + libraryId + "/" + UUID.randomUUID()
                    + (thumbnails.isCwebpAvailable() ? ".webp" : ".jpg");
            Path thumbnail = properties.thumbnailsDir().resolve(thumbnailPath);
            try {
                if (!checksum.equals(IngestWorkerService.computeSha256(savedFile))) {
                    throw new IOException("Cover changed during import");
                }
                thumbnails.generateThumbnail(savedFile, thumbnail);
                cover.setChapterId(chapterId);
                cover.setChecksum(checksum);
                cover.setSuffix(suffix);
                cover.setLocalPath(uploaded.localPath());
                cover.setThumbnailPath(thumbnailPath);
                transactions.executeWithoutResult(status -> updateDisplayCover(cover));
            } catch (IOException | RuntimeException e) {
                deleteQuietly(savedLocation);
                try {
                    Files.deleteIfExists(thumbnail);
                } catch (IOException cleanup) {
                    e.addSuppressed(cleanup);
                }
                throw e;
            }
            if (previousLocalPath != null) {
                deleteQuietly(StorageLocation.local(previousLocalPath));
            }
        } finally {
            lock.unlock();
        }
    }

    private void updateDisplayCover(ChapterCoverFileEntity cover) {
        ChapterEntity chapter = chapters.findById(cover.getChapterId())
                .orElseThrow(() -> new IllegalStateException("Chapter missing during cover import"));
        covers.save(cover);
        if (chapter.isCoverLocked()) {
            return;
        }
        String oldPath = chapter.getCoverPath();
        String newPath = cover.getThumbnailPath();
        chapter.setCoverPath(newPath);
        series.findById(chapter.getSeriesId())
                .filter(entry -> !entry.isCoverLocked() && inheritsCover(entry.getCoverPath(), oldPath))
                .ifPresent(entry -> entry.setCoverPath(newPath));
        volumes.findById(chapter.getVolumeId())
                .filter(entry -> !entry.isCoverLocked() && inheritsCover(entry.getCoverPath(), oldPath))
                .ifPresent(entry -> entry.setCoverPath(newPath));
    }

    public void syncToDrive(long chapterId, long libraryId, Supplier<String> relativeDirectory) throws IOException {
        Lock lock = locks.get(chapterId);
        lock.lock();
        try {
            ChapterCoverFileEntity cover = covers.findById(chapterId).orElse(null);
            if (cover == null || hasCurrentRemoteCopy(cover)) {
                return;
            }
            StorageLocation previous = cover.getGdriveFileId() == null ? null : remoteLocation(cover);
            ChapterEntity chapter = chapters.findById(chapterId).orElseThrow();
            String filename = beside(Path.of(chapter.getOriginalFilename()), cover.getSuffix()).getFileName().toString();
            var result = storage.getProvider(StorageType.GDRIVE_ENC).upload(localPath(cover),
                    new UploadMetadata(libraryId, filename, cover.getChecksum(),
                            UUID.randomUUID() + ".enc", null, relativeDirectory.get()));
            cover.setGdriveFileId(result.gdriveFileId());
            cover.setEncryptedName(result.encryptedName());
            cover.setKeyId(result.keyId());
            cover.setRemoteChecksum(cover.getChecksum());
            try {
                covers.save(cover);
            } catch (RuntimeException e) {
                deleteQuietly(remoteLocation(cover));
                throw e;
            }
            if (previous != null && !previous.gdriveFileId().equals(cover.getGdriveFileId())) {
                deleteQuietly(previous);
            }
        } finally {
            lock.unlock();
        }
    }

    public void restoreBeside(long chapterId, Path archive) throws IOException {
        Lock lock = locks.get(chapterId);
        lock.lock();
        try {
            ChapterCoverFileEntity cover = covers.findById(chapterId).orElse(null);
            if (cover == null) {
                return;
            }
            Path target = beside(archive, cover.getSuffix());
            Path raw = localPath(cover);
            boolean managedArchive = isManagedArchive(archive);
            if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
                if (hasExpectedBytes(target, cover)) {
                    if (!hasExpectedBytes(raw, cover)) {
                        copyAtomically(target, raw);
                    }
                    ensureThumbnail(cover, target);
                    return;
                }
                if (!managedArchive) {
                    throw new IOException("A different cover already exists beside " + archive.getFileName());
                }
            }
            if (!hasExpectedBytes(raw, cover)) {
                if (!hasCurrentRemoteCopy(cover)) {
                    throw new IOException("Stored cover file is missing for chapter " + chapterId);
                }
                downloadRaw(cover, raw);
            }
            copyAtomically(raw, target);
            ensureThumbnail(cover, raw);
            if (managedArchive) {
                for (String suffix : SUFFIXES) {
                    if (!suffix.equals(cover.getSuffix())) {
                        Files.deleteIfExists(beside(archive, suffix));
                    }
                }
            }
        } finally {
            lock.unlock();
        }
    }

    public void keepChapterLocally(long chapterId) {
        Lock lock = locks.get(chapterId);
        lock.lock();
        try {
            transactions.executeWithoutResult(status -> {
                ChapterEntity chapter = chapters.findById(chapterId).orElseThrow();
                chapter.setStorageType(StorageType.LOCAL.name());
                chapter.setGdriveFileId(null);
                chapter.setEncryptedName(null);
                chapter.setKeyId(null);
                covers.findById(chapterId).ifPresent(cover -> {
                    cover.setGdriveFileId(null);
                    cover.setEncryptedName(null);
                    cover.setKeyId(null);
                    cover.setRemoteChecksum(null);
                });
            });
        } finally {
            lock.unlock();
        }
    }

    public void removeManagedCopies(Path archive) throws IOException {
        if (isManagedArchive(archive)) {
            for (String suffix : SUFFIXES) {
                Files.deleteIfExists(beside(archive, suffix));
            }
        }
    }

    private boolean isManagedArchive(Path archive) {
        return archive.startsWith(properties.cacheDir()) || archive.startsWith(properties.localStorageDir());
    }

    public List<StorageLocation> collectDeleteTargets(long chapterId, boolean deleteRemote) {
        return covers.findById(chapterId)
                .map(cover -> toDeleteLocations(cover, deleteRemote))
                .orElseGet(List::of);
    }

    public List<StorageLocation> collectDeleteTargets(List<Long> chapterIds, boolean deleteRemote) {
        if (chapterIds == null || chapterIds.isEmpty()) {
            return List.of();
        }
        List<StorageLocation> targets = new ArrayList<>();
        for (ChapterCoverFileEntity cover : covers.findAllById(chapterIds)) {
            targets.addAll(toDeleteLocations(cover, deleteRemote));
        }
        return targets;
    }

    public void deleteLocations(List<StorageLocation> locations) {
        if (locations == null || locations.isEmpty()) {
            return;
        }
        for (StorageLocation location : locations) {
            deleteQuietly(location);
        }
    }

    public void delete(long chapterId, boolean deleteRemote) {
        List<StorageLocation> targets = collectDeleteTargets(chapterId, deleteRemote);
        if (targets.isEmpty()) {
            return;
        }
        Runnable cleanup = () -> deleteLocations(targets);
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    cleanup.run();
                }
            });
        } else {
            cleanup.run();
        }
    }

    private List<StorageLocation> toDeleteLocations(ChapterCoverFileEntity cover, boolean deleteRemote) {
        List<StorageLocation> locations = new ArrayList<>(2);
        if (cover.getLocalPath() != null && !cover.getLocalPath().isBlank()) {
            locations.add(StorageLocation.local(cover.getLocalPath()));
        }
        if (deleteRemote && cover.getGdriveFileId() != null && !cover.getGdriveFileId().isBlank()) {
            locations.add(remoteLocation(cover));
        }
        return locations;
    }

    private Path localPath(ChapterCoverFileEntity cover) {
        Path root = properties.localStorageDir().normalize();
        Path file = root.resolve(cover.getLocalPath()).normalize();
        if (!file.startsWith(root) || file.equals(root)) {
            throw new IllegalStateException("Invalid stored cover path");
        }
        return file;
    }

    private void ensureThumbnail(ChapterCoverFileEntity cover, Path raw) throws IOException {
        Path thumbnail = properties.thumbnailsDir().resolve(cover.getThumbnailPath());
        if (!Files.isRegularFile(thumbnail)) {
            thumbnails.generateThumbnail(raw, thumbnail);
        }
    }

    private void downloadRaw(ChapterCoverFileEntity cover, Path raw) throws IOException {
        Files.createDirectories(raw.getParent());
        Path temp = Files.createTempFile(raw.getParent(), ".cover-", ".tmp");
        try {
            storage.getProvider(StorageType.GDRIVE_ENC).downloadTo(remoteLocation(cover), temp);
            if (!cover.getChecksum().equals(IngestWorkerService.computeSha256(temp))) {
                throw new IOException("Downloaded cover checksum does not match");
            }
            moveAtomically(temp, raw);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    private void deleteQuietly(StorageLocation location) {
        try {
            storage.getProvider(location.storageType()).delete(location);
        } catch (IOException | RuntimeException e) {
            log.warn("Could not remove managed cover file: type={}, localPath={}, gdriveFileId={}",
                    location.storageType(), location.localPath(), location.gdriveFileId(), e);
        }
    }

    private static boolean hasCurrentRemoteCopy(ChapterCoverFileEntity cover) {
        return cover.getGdriveFileId() != null && cover.getChecksum().equals(cover.getRemoteChecksum());
    }

    private static boolean hasExpectedBytes(Path file, ChapterCoverFileEntity cover) throws IOException {
        return Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)
                && cover.getChecksum().equals(IngestWorkerService.computeSha256(file));
    }

    private static StorageLocation remoteLocation(ChapterCoverFileEntity cover) {
        return new StorageLocation(StorageType.GDRIVE_ENC, null, cover.getGdriveFileId(),
                cover.getEncryptedName(), cover.getKeyId(), null);
    }

    private static boolean inheritsCover(String current, String oldChapterCover) {
        return current == null || current.isBlank() || current.equals(oldChapterCover);
    }

    private static Path beside(Path archive, String suffix) {
        String filename = archive.getFileName().toString();
        int extension = filename.lastIndexOf('.');
        String stem = extension > 0 ? filename.substring(0, extension) : filename;
        return archive.resolveSibling(stem + suffix);
    }

    private static void copyAtomically(Path source, Path target) throws IOException {
        Files.createDirectories(target.getParent());
        Path temp = Files.createTempFile(target.getParent(), ".cover-", ".tmp");
        try {
            Files.copy(source, temp, StandardCopyOption.REPLACE_EXISTING);
            moveAtomically(temp, target);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    private static void moveAtomically(Path source, Path target) throws IOException {
        try {
            Files.move(source, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }
}
