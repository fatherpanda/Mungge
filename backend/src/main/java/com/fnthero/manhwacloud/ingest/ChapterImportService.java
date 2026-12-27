package com.fnthero.manhwacloud.ingest;

import com.fnthero.manhwacloud.archive.ArchiveEntryInfo;
import com.fnthero.manhwacloud.archive.ArchiveReader;
import com.fnthero.manhwacloud.archive.ArchiveReaderFactory;
import com.fnthero.manhwacloud.cache.ChapterCacheResolver;
import com.fnthero.manhwacloud.cache.PageThumbnailService;
import com.fnthero.manhwacloud.config.AppProperties;
import com.fnthero.manhwacloud.domain.ChapterEntity;
import com.fnthero.manhwacloud.domain.ChapterPageEntity;
import com.fnthero.manhwacloud.domain.ChapterPageRepository;
import com.fnthero.manhwacloud.domain.ChapterRepository;
import com.fnthero.manhwacloud.domain.LibraryEntity;
import com.fnthero.manhwacloud.domain.SeriesEntity;
import com.fnthero.manhwacloud.domain.SeriesRepository;
import com.fnthero.manhwacloud.domain.VolumeEntity;
import com.fnthero.manhwacloud.domain.VolumeRepository;
import com.fnthero.manhwacloud.gdrive.GoogleDriveApiException;
import com.fnthero.manhwacloud.metadata.ComicInfoMetadata;
import com.fnthero.manhwacloud.metadata.ComicInfoXmlParser;
import com.fnthero.manhwacloud.metadata.FilenameSeriesParser;
import com.fnthero.manhwacloud.metadata.ParsedFilename;
import com.fnthero.manhwacloud.storage.LocalStorageProvider;
import com.fnthero.manhwacloud.storage.StorageLocation;
import com.fnthero.manhwacloud.storage.StorageProvider;
import com.fnthero.manhwacloud.storage.StorageProviderRegistry;
import com.fnthero.manhwacloud.storage.StorageType;
import com.fnthero.manhwacloud.storage.UploadMetadata;
import com.fnthero.manhwacloud.storage.UploadResult;
import com.google.common.util.concurrent.Striped;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.text.Normalizer;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.locks.Lock;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

@Service
public class ChapterImportService {

    private static final Logger log = LoggerFactory.getLogger(ChapterImportService.class);
    private static final Set<String> EXTENSIONS = Set.of("zip", "cbz", "rar", "cbr", "7z", "cb7");
    private static final Pattern WEBTOON_NUMBER = Pattern.compile("(?:^|[ ._-])(\\d+(?:\\.\\d+)?)$");
    private static final Duration STAGING_TTL = Duration.ofHours(24);

    private final SeriesRepository series;
    private final VolumeRepository volumes;
    private final ChapterRepository chapters;
    private final ChapterPageRepository pages;
    private final IngestPersistenceHelper persistence;
    private final IngestWorkerService ingest;
    private final ArchiveReaderFactory archives;
    private final ComicInfoXmlParser comicInfo;
    private final FilenameSeriesParser filenames;
    private final StorageProviderRegistry storage;
    private final ChapterCacheResolver cache;
    private final PageThumbnailService thumbnails;
    private final AppProperties properties;
    private final JdbcTemplate jdbc;
    private final ReadingRecordTransfer records;
    private final TransactionTemplate transaction;
    private final Striped<Lock> imports = Striped.lock(128);

    public ChapterImportService(SeriesRepository series, VolumeRepository volumes, ChapterRepository chapters,
            ChapterPageRepository pages, IngestPersistenceHelper persistence, IngestWorkerService ingest,
            ArchiveReaderFactory archives, ComicInfoXmlParser comicInfo, FilenameSeriesParser filenames,
            StorageProviderRegistry storage, ChapterCacheResolver cache, PageThumbnailService thumbnails,
            AppProperties properties, JdbcTemplate jdbc, TransactionTemplate transaction) {
        this.series = series;
        this.volumes = volumes;
        this.chapters = chapters;
        this.pages = pages;
        this.persistence = persistence;
        this.ingest = ingest;
        this.archives = archives;
        this.comicInfo = comicInfo;
        this.filenames = filenames;
        this.storage = storage;
        this.cache = cache;
        this.thumbnails = thumbnails;
        this.properties = properties;
        this.jdbc = jdbc;
        this.records = new ReadingRecordTransfer(jdbc);
        this.transaction = transaction;
    }

    public List<Suggestion> preview(long seriesId, List<String> names) {
        SeriesEntity item = requireSeries(seriesId);
        LibraryEntity library = persistence.getLibrary(item.getLibraryId());
        return names.stream().map(name -> suggest(library, safeFilename(name))).toList();
    }

    public Job stage(long seriesId, long userId, UUID id, Action action, Long chapterId, MultipartFile file)
            throws IOException {
        Lock lock = imports.get(id);
        lock.lock();
        try {
            Job existing = lookup(id).stream().findFirst().orElse(null);
            if (existing != null) {
                verifyOwner(existing, seriesId, userId);
                if (existing.action() != action || !Objects.equals(existing.targetChapterId(), chapterId)) {
                    throw conflict("Upload ID already belongs to a different operation");
                }
                return existing;
            }
            requireSeries(seriesId);
            ChapterEntity target = target(seriesId, action, chapterId);
            String original = safeFilename(file.getOriginalFilename());
            if (file.isEmpty()) {
                throw new IllegalArgumentException("Archive is empty");
            }
            Path path = stagedFile(id, original);
            Files.createDirectories(path.getParent());
            if (Files.getFileStore(path.getParent()).getUsableSpace() <= file.getSize()) {
                throw new ResponseStatusException(HttpStatus.INSUFFICIENT_STORAGE, "Not enough staging space");
            }
            try {
                file.transferTo(path);
                jdbc.update("""
                        INSERT INTO chapter_imports(id, series_id, user_id, original_filename, action, target_chapter_id,
                            target_version, status, updated_at) VALUES(?,?,?,?,?,?,?,'STAGED',?)
                        """, id.toString(), seriesId, userId, original, action.name(), chapterId,
                        target == null ? null : target.getContentVersion(), now());
            } catch (IOException | RuntimeException ex) {
                deleteStaged(path);
                throw ex;
            }
            return get(seriesId, userId, id);
        } finally {
            lock.unlock();
        }
    }

    public Job analyze(long seriesId, long userId, UUID id) throws IOException {
        Lock lock = imports.get(id);
        lock.lock();
        try {
            Job job = get(seriesId, userId, id);
            if ("READY".equals(job.status()) || "DONE".equals(job.status())) {
                return job;
            }
            try {
                Path incoming = stagedFile(id, job.originalFilename());
                ArchiveReader reader = archives.getReader(incoming);
                List<ArchiveEntryInfo> images = requireImages(reader, incoming);
                byte[] raw = reader.readComicInfoXml(incoming).orElse(null);
                ComicInfoMetadata metadata = raw == null ? null : comicInfo.parse(raw);
                String checksum = IngestWorkerService.computeSha256(incoming);
                ChapterEntity old = target(seriesId, job.action(), job.targetChapterId());
                ensureVersion(job, old);
                jdbc.update("DELETE FROM import_page_matches WHERE import_id=?", id.toString());
                String layout = switch (job.action()) {
                    case ADD -> null;
                    case RELINK -> {
                        if (!old.getOriginalChecksum().equals(checksum)) {
                            throw conflict("Only an identical archive can restore a missing original");
                        }
                        yield "SAME";
                    }
                    case REPLACE -> comparePages(id, old, incoming, reader, images, checksum);
                };
                jdbc.update("""
                        UPDATE chapter_imports SET status='READY', checksum=?, new_pages=?, old_pages=?,
                            page_layout=?, suggested_volume=?, suggested_chapter=?, updated_at=?, error=NULL WHERE id=?
                        """, checksum, images.size(), old == null ? null : old.getTotalPages(), layout,
                        metadata == null ? null : metadata.volume(), metadata == null ? null : metadata.number(),
                        now(), id.toString());
                return get(seriesId, userId, id);
            } catch (IOException | RuntimeException ex) {
                fail(id, ex);
                throw ex;
            }
        } finally {
            lock.unlock();
        }
    }

    public Job commit(long seriesId, long userId, UUID id, Commit request) throws IOException {
        Lock lock = imports.get(id);
        lock.lock();
        try {
            Job job = get(seriesId, userId, id);
            if ("DONE".equals(job.status())) {
                return job;
            }
            if (job.checksum() == null) {
                throw conflict("Analyze the archive before registering it");
            }
            if (job.impact() != null && job.impact().requiresConfirmation() && !request.confirmPageReset()) {
                throw conflict("Confirm archiving unmatched reading records");
            }
            SeriesEntity item = requireSeries(seriesId);
            LibraryEntity library = persistence.getLibrary(item.getLibraryId());
            ChapterEntity old = target(seriesId, job.action(), job.targetChapterId());
            ensureVersion(job, old);
            if (job.action() == Action.ADD) {
                requireNumber(request.volumeNumber(), "Volume");
                requireNumber(request.chapterNumber(), "Chapter");
                checkSlot(item.getId(), request.volumeNumber(), request.chapterNumber());
            } else if (job.action() == Action.REPLACE && old.getOriginalChecksum().equals(job.checksum())) {
                Lock write = cache.getChapterLock(old.getId()).writeLock();
                write.lock();
                try {
                    ensureVersion(job, target(seriesId, job.action(), job.targetChapterId()));
                    if (isMissing(old)) {
                        throw conflict("Use original relink for an identical missing archive");
                    }
                    finish(job, old.getId());
                } finally {
                    write.unlock();
                }
                deleteStaged(stagedFile(id, job.originalFilename()));
                return get(seriesId, userId, id);
            }

            Path incoming = stagedFile(id, job.originalFilename());
            String filename = job.action() == Action.RELINK ? old.getOriginalFilename() : safeFilename(request.filename());
            if (job.action() == Action.ADD && !extension(filename).equalsIgnoreCase(extension(job.originalFilename()))) {
                throw new IllegalArgumentException("The original archive extension must be retained");
            }
            if (job.action() == Action.REPLACE && !extension(filename).equalsIgnoreCase(extension(job.originalFilename()))) {
                filename = filename.substring(0, filename.lastIndexOf('.') + 1) + extension(job.originalFilename());
            }
            String finalName = filename;
            if (job.action() == Action.RELINK && !isMissing(old)) {
                throw conflict("The existing original is still available");
            }
            if (!Objects.equals(IngestWorkerService.computeSha256(incoming), job.checksum())) {
                throw conflict("The staged archive has changed");
            }
            ArchiveReader reader = archives.getReader(incoming);
            List<ArchiveEntryInfo> images = requireImages(reader, incoming);
            boolean transfer = job.action() == Action.REPLACE && !"SAME".equals(job.pageLayout());
            StorageType type = StorageType.valueOf(old == null ? library.getDefaultStorageType() : old.getStorageType());
            StorageProvider provider = storage.getProvider(type);
            String object = type == StorageType.GDRIVE_ENC ? UUID.randomUUID() + ".enc" : null;
            UploadMetadata metadata = new UploadMetadata(library.getId(), finalName, job.checksum(), object,
                    object == null ? null : object.getBytes(StandardCharsets.UTF_8), "series-" + seriesId);
            UploadResult uploaded = null;
            String cleanupId = UUID.randomUUID().toString();
            long originalSize = Files.size(incoming);
            try {
                uploaded = provider instanceof LocalStorageProvider local
                        ? local.uploadToSeries(incoming, metadata, seriesId)
                        : provider.upload(incoming, metadata);
                UploadResult saved = uploaded;
                jdbc.update("""
                        INSERT INTO chapter_import_cleanup(id, storage_type, local_path, drive_file_id, encrypted_name,
                            key_id, due_at) VALUES(?,?,?,?,?,?,?)
                        """, cleanupId, saved.storageType().name(), saved.localPath(), saved.gdriveFileId(),
                        saved.encryptedName(), saved.keyId(), now() + STAGING_TTL.toMillis());
                String cover = job.action() == Action.ADD
                        ? ingest.generateCoverThumbnail(library.getId(), reader, incoming, images.getFirst()) : null;
                Lock scan = ingest.libraryScanLock(library.getId());
                Lock write = old == null ? null : cache.getChapterLock(old.getId()).writeLock();
                scan.lock();
                try {
                    if (write != null) write.lock();
                    try {
                        if (job.action() == Action.RELINK && !isMissing(old)) {
                            throw conflict("The existing original became available");
                        }
                        transaction.executeWithoutResult(ignored -> {
                            save(job, request, finalName, saved, images, cover, transfer, originalSize);
                            jdbc.update("DELETE FROM chapter_import_cleanup WHERE id=?", cleanupId);
                        });
                        uploaded = null;
                        if (job.action() == Action.REPLACE) {
                            thumbnails.deleteChapterPreviews(old.getId(), false);
                        }
                        if (old != null) {
                            deleteOldCache(old);
                        }
                    } finally {
                        if (write != null) write.unlock();
                    }
                } finally {
                    scan.unlock();
                }
            } catch (IOException | RuntimeException ex) {
                if (uploaded != null) {
                    if (deleteStored(provider, new StorageLocation(uploaded.storageType(), uploaded.localPath(),
                            uploaded.gdriveFileId(), uploaded.encryptedName(), uploaded.keyId(), null))) {
                        jdbc.update("DELETE FROM chapter_import_cleanup WHERE id=?", cleanupId);
                    }
                }
                fail(id, ex);
                throw ex;
            }
            deleteStaged(incoming);
            return get(seriesId, userId, id);
        } finally {
            lock.unlock();
        }
    }

    private void save(Job job, Commit request, String filename, UploadResult upload, List<ArchiveEntryInfo> images,
            String cover, boolean transfer, long originalSize) {
        SeriesEntity item = requireSeries(job.seriesId());
        ChapterEntity chapter = target(job.seriesId(), job.action(), job.targetChapterId());
        ensureVersion(job, chapter);
        ChapterEntity duplicate = chapters.findByLibraryIdAndOriginalChecksum(item.getLibraryId(), job.checksum()).orElse(null);
        if (duplicate != null && (chapter == null || !duplicate.getId().equals(chapter.getId()))) {
            throw conflict("This archive is already registered in the library");
        }
        int previousPages = chapter == null ? 0 : chapter.getTotalPages();
        if (chapter == null) {
            checkSlot(item.getId(), request.volumeNumber(), request.chapterNumber());
            VolumeEntity volume = volumes.findBySeriesIdAndVolumeNumber(item.getId(), request.volumeNumber())
                    .orElseGet(() -> {
                        VolumeEntity created = new VolumeEntity();
                        created.setSeriesId(item.getId());
                        created.setVolumeNumber(request.volumeNumber());
                        created.setName(request.volumeNumber() == 0 ? "전체 회차" : formatNumber(request.volumeNumber()) + "권");
                        created.setCoverPath(cover);
                        return volumes.save(created);
                    });
            chapter = new ChapterEntity();
            chapter.setLibraryId(item.getLibraryId());
            chapter.setSeriesId(item.getId());
            chapter.setVolumeId(volume.getId());
            chapter.setChapterNumber(request.chapterNumber());
            chapter.setTitle(filename.substring(0, filename.lastIndexOf('.')));
            chapter.setCoverPath(cover);
            chapter.setManuallyPlaced(true);
            if (!item.isCoverLocked() && item.getCoverPath() == null) item.setCoverPath(cover);
        } else if (job.action() == Action.REPLACE) {
            jdbc.update("""
                    UPDATE chapter_imports SET previous_local_path=?, previous_drive_file_id=?,
                        previous_encrypted_name=?, previous_key_id=? WHERE id=?
                    """, chapter.getLocalPath(), chapter.getGdriveFileId(), chapter.getEncryptedName(),
                    chapter.getKeyId(), job.id().toString());
            jdbc.update("""
                    INSERT INTO chapter_import_cleanup(id, storage_type, drive_file_id, encrypted_name, key_id, due_at)
                    SELECT ?, 'GDRIVE_ENC', gdrive_file_id, encrypted_name, key_id, ?
                    FROM chapter_thumbnail_bundles WHERE chapter_id=?
                    """, UUID.randomUUID().toString(), now(), chapter.getId());
            jdbc.update("DELETE FROM chapter_thumbnail_bundles WHERE chapter_id=?", chapter.getId());
            chapter.setContentVersion(chapter.getContentVersion() + 1);
            chapter.setManuallyPlaced(true);
        }
        chapter.setOriginalFilename(filename);
        chapter.setOriginalChecksum(job.checksum());
        chapter.setFileSize(originalSize);
        chapter.setFileFormat(IngestWorkerService.detectFileFormat(filename));
        chapter.setStorageType(upload.storageType().name());
        chapter.setLocalPath(upload.localPath());
        chapter.setGdriveFileId(upload.gdriveFileId());
        chapter.setEncryptedName(upload.encryptedName());
        chapter.setKeyId(upload.keyId());
        chapter.setCached(false);
        chapter.setCachedAt(null);
        if (job.action() != Action.RELINK) {
            chapter.setTotalPages(images.size());
        }
        chapters.saveAndFlush(chapter);
        long chapterId = chapter.getId();
        if (job.action() != Action.RELINK) {
            if (job.action() == Action.REPLACE) {
                jdbc.update("DELETE FROM chapter_pages WHERE chapter_id=?", chapterId);
            }
            List<ChapterPageEntity> entries = new ArrayList<>();
            for (int i = 0; i < images.size(); i++) {
                ChapterPageEntity page = new ChapterPageEntity();
                page.setChapterId(chapterId);
                page.setPageNumber(i + 1);
                page.setEntryName(images.get(i).entryName());
                entries.add(page);
            }
            pages.saveAll(entries);
            item.setTotalPages(Math.max(0, item.getTotalPages() - previousPages + images.size()));
            series.save(item);
        }
        if (transfer) {
            records.apply(job, request.confirmPageReset());
        }
        finish(job, chapterId);
    }

    public Job get(long seriesId, long userId, UUID id) {
        Job job = lookup(id).stream().findFirst().orElseThrow(ChapterImportService::notFound);
        verifyOwner(job, seriesId, userId);
        return job;
    }

    public void cancel(long seriesId, long userId, UUID id) {
        Lock lock = imports.get(id);
        lock.lock();
        try {
            Job job = get(seriesId, userId, id);
            if ("DONE".equals(job.status())) throw conflict("The chapter is already registered");
            deleteStaged(stagedFile(id, job.originalFilename()));
            jdbc.update("DELETE FROM chapter_imports WHERE id=?", id.toString());
        } finally {
            lock.unlock();
        }
    }

    @Scheduled(fixedDelay = 3600000, initialDelay = 3600000)
    public void expireStaging() {
        long deadline = now() - STAGING_TTL.toMillis();
        List<Job> expired = jdbc.query("SELECT * FROM chapter_imports WHERE updated_at < ? AND status != 'DONE'",
                this::map, deadline);
        for (Job job : expired) {
            Lock lock = imports.get(job.id());
            if (!lock.tryLock()) continue;
            try {
                int removed = jdbc.update("DELETE FROM chapter_imports WHERE id=? AND status != 'DONE' AND updated_at < ?",
                        job.id().toString(), deadline);
                if (removed > 0) deleteStaged(stagedFile(job.id(), job.originalFilename()));
            } finally {
                lock.unlock();
            }
        }
        clearOrphanStaging(deadline);
    }

    private void clearOrphanStaging(long deadline) {
        if (!Files.isDirectory(stagingRoot())) return;
        try (var children = Files.list(stagingRoot())) {
            for (Path folder : children.filter(Files::isDirectory).toList()) {
                UUID id;
                try {
                    id = UUID.fromString(folder.getFileName().toString());
                } catch (IllegalArgumentException ex) {
                    continue;
                }
                Lock lock = imports.get(id);
                if (!lock.tryLock()) continue;
                try {
                    if (Files.getLastModifiedTime(folder).toMillis() >= deadline
                            || lookup(id).stream().anyMatch(job -> !"DONE".equals(job.status()))) continue;
                    try (var contents = Files.list(folder)) {
                        for (Path file : contents.filter(Files::isRegularFile).toList()) {
                            Files.deleteIfExists(file);
                        }
                    }
                    Files.deleteIfExists(folder);
                } finally {
                    lock.unlock();
                }
            }
        } catch (IOException ex) {
            log.warn("Could not remove orphaned chapter staging files", ex);
        }
    }

    private Suggestion suggest(LibraryEntity library, String name) {
        ParsedFilename parsed = filenames.parse(name);
        Double volume = parsed.volumeNumber();
        Double chapter = parsed.chapterNumber();
        if ("WEBTOON".equals(library.getType()) && chapter == null) {
            Matcher match = WEBTOON_NUMBER.matcher(name.substring(0, name.lastIndexOf('.')));
            if (match.find()) {
                chapter = Double.valueOf(match.group(1));
                volume = 0.0;
            }
        }
        if (chapter == null && volume != null) chapter = volume;
        return new Suggestion(name, volume == null ? 0.0 : volume, chapter);
    }

    private String comparePages(UUID id, ChapterEntity old, Path incoming, ArchiveReader reader,
            List<ArchiveEntryInfo> images, String checksum) throws IOException {
        if (old.getOriginalChecksum().equals(checksum)) return "SAME";
        List<String> next = fingerprint(incoming, reader, images);
        List<String> current;
        try {
            current = cache.withCachedChapter(old.getId(), path -> {
                var entries = pages.findByChapterIdOrderByPageNumberAsc(old.getId());
                List<ArchiveEntryInfo> oldImages = new ArrayList<>();
                for (var page : entries) {
                    if (page.getPageNumber() != oldImages.size() + 1) throw new IOException("Missing page");
                    oldImages.add(new ArchiveEntryInfo(page.getEntryName(), 0));
                }
                return fingerprint(path, archives.getReader(path), oldImages);
            });
        } catch (IOException | RuntimeException ex) {
            return "UNKNOWN";
        }
        if (current.size() != old.getTotalPages()) return "UNKNOWN";
        if (current.equals(next)) return "SAME";
        Map<String, Integer> before = uniquePages(current);
        Map<String, Integer> after = uniquePages(next);
        List<Object[]> matches = new ArrayList<>();
        before.forEach((hash, page) -> {
            int destination = after.getOrDefault(hash, 0);
            if (page > 0 && destination > 0) matches.add(new Object[]{id.toString(), page, destination});
        });
        jdbc.batchUpdate("INSERT INTO import_page_matches(import_id, old_page, new_page) VALUES(?,?,?)", matches);
        return "DIFFERENT";
    }

    private static Map<String, Integer> uniquePages(List<String> hashes) {
        Map<String, Integer> pages = new HashMap<>();
        for (int i = 0; i < hashes.size(); i++) {
            pages.merge(hashes.get(i), i + 1, (first, duplicate) -> 0);
        }
        return pages;
    }

    private static List<String> fingerprint(Path path, ArchiveReader reader, List<ArchiveEntryInfo> images)
            throws IOException {
        List<String> result = new ArrayList<>(images.size());
        for (ArchiveEntryInfo image : images) {
            MessageDigest digest;
            try {
                digest = MessageDigest.getInstance("SHA-256");
            } catch (NoSuchAlgorithmException ex) {
                throw new IllegalStateException(ex);
            }
            reader.extractEntry(path, image.entryName(), new DigestOutputStream(OutputStream.nullOutputStream(), digest));
            result.add(HexFormat.of().formatHex(digest.digest()));
        }
        return result;
    }

    private boolean isMissing(ChapterEntity chapter) throws IOException {
        if (StorageType.LOCAL.name().equals(chapter.getStorageType())) {
            return Files.notExists(cache.resolveChapterFilePath(chapter));
        }
        Path temp = Files.createTempFile(stagingRoot(), "check-", ".archive");
        try {
            storage.getProvider(StorageType.GDRIVE_ENC).downloadTo(new StorageLocation(StorageType.GDRIVE_ENC,
                    null, chapter.getGdriveFileId(), chapter.getEncryptedName(), chapter.getKeyId(), null), temp);
            return false;
        } catch (GoogleDriveApiException ex) {
            if (ex.getStatusCode() == 404) return true;
            throw ex;
        } catch (NoSuchFileException ex) {
            throw new IOException("Could not verify the Drive original", ex);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    private void checkSlot(long seriesId, double volume, double chapter) {
        volumes.findBySeriesIdAndVolumeNumber(seriesId, volume).ifPresent(existing -> {
            if (chapters.existsByVolumeIdAndChapterNumber(existing.getId(), chapter)) {
                throw conflict("The volume and chapter number already exist");
            }
        });
    }

    private List<Job> lookup(UUID id) {
        return transaction.execute(ignored ->
                jdbc.query("SELECT * FROM chapter_imports WHERE id=?", this::map, id.toString()));
    }

    private Job map(ResultSet row, int index) throws SQLException {
        return new Job(UUID.fromString(row.getString("id")), row.getLong("series_id"), row.getLong("user_id"),
                row.getString("original_filename"), Action.valueOf(row.getString("action")),
                nullableLong(row, "target_chapter_id"), nullableLong(row, "target_version"), row.getString("status"),
                row.getString("checksum"), nullableInt(row, "new_pages"), nullableInt(row, "old_pages"),
                row.getString("page_layout"), nullableDouble(row, "suggested_volume"),
                nullableDouble(row, "suggested_chapter"), nullableLong(row, "result_chapter_id"), row.getString("error"),
                "REPLACE".equals(row.getString("action")) && "READY".equals(row.getString("status"))
                        ? records.impact(row.getString("id"), row.getLong("target_chapter_id"), row.getString("page_layout"))
                        : null);
    }

    private static Long nullableLong(ResultSet row, String column) throws SQLException {
        long value = row.getLong(column);
        return row.wasNull() ? null : value;
    }

    private static Integer nullableInt(ResultSet row, String column) throws SQLException {
        int value = row.getInt(column);
        return row.wasNull() ? null : value;
    }

    private static Double nullableDouble(ResultSet row, String column) throws SQLException {
        double value = row.getDouble(column);
        return row.wasNull() ? null : value;
    }

    private void finish(Job job, long chapterId) {
        jdbc.update("UPDATE chapter_imports SET status='DONE', error=NULL, result_chapter_id=?, updated_at=? WHERE id=?",
                chapterId, now(), job.id().toString());
    }

    private void fail(UUID id, Exception ex) {
        jdbc.update("UPDATE chapter_imports SET status='FAILED', error=?, updated_at=? WHERE id=? AND status != 'DONE'",
                ex instanceof ResponseStatusException status ? status.getReason() : "Archive processing failed",
                now(), id.toString());
    }

    private void deleteOldCache(ChapterEntity old) {
        if (StorageType.GDRIVE_ENC.name().equals(old.getStorageType())) {
            Path path = cache.resolveChapterFilePath(old);
            if (path.startsWith(properties.cacheDir())) {
                try {
                    Files.deleteIfExists(path);
                } catch (IOException ex) {
                    log.warn("Could not remove obsolete chapter cache {}", old.getId(), ex);
                }
            }
        }
    }

    @Scheduled(fixedDelay = 3600000, initialDelay = 3600000)
    public void cleanUnreferencedObjects() {
        record Retired(String id, StorageLocation location) {}
        List<Retired> due = jdbc.query("""
                SELECT * FROM chapter_import_cleanup WHERE due_at < ? ORDER BY due_at LIMIT 100
                """, (row, index) -> new Retired(row.getString("id"), new StorageLocation(
                StorageType.valueOf(row.getString("storage_type")), row.getString("local_path"),
                row.getString("drive_file_id"), row.getString("encrypted_name"), row.getString("key_id"), null)), now());
        for (Retired file : due) {
            StorageLocation location = file.location();
            boolean referenced = !jdbc.queryForList("""
                    SELECT id FROM chapters WHERE local_path=? OR gdrive_file_id=?
                    """, Long.class, location.localPath(), location.gdriveFileId()).isEmpty();
            if (referenced || deleteStored(storage.getProvider(location.storageType()), location)) {
                jdbc.update("DELETE FROM chapter_import_cleanup WHERE id=?", file.id());
            }
        }
    }

    private boolean deleteStored(StorageProvider provider, StorageLocation location) {
        try {
            provider.delete(location);
            return true;
        } catch (GoogleDriveApiException ex) {
            if (ex.getStatusCode() == 404) return true;
            log.warn("Could not clean up an unreferenced chapter object", ex);
            return false;
        } catch (IOException | RuntimeException ex) {
            log.warn("Could not clean up an unreferenced chapter object", ex);
            return false;
        }
    }

    private SeriesEntity requireSeries(long id) {
        return series.findById(id).orElseThrow(ChapterImportService::notFound);
    }

    private ChapterEntity target(long seriesId, Action action, Long id) {
        if (action == Action.ADD && id == null) return null;
        if (action == Action.ADD || id == null) throw new IllegalArgumentException("Invalid target chapter");
        return chapters.findById(id).filter(c -> c.getSeriesId() == seriesId).orElseThrow(ChapterImportService::notFound);
    }

    private static void ensureVersion(Job job, ChapterEntity chapter) {
        if (chapter != null && !Objects.equals(job.targetVersion(), chapter.getContentVersion())) {
            throw conflict("The target archive changed since the import started");
        }
    }

    private static void verifyOwner(Job job, long seriesId, long userId) {
        if (job.seriesId() != seriesId || job.userId() != userId) throw notFound();
    }

    private static List<ArchiveEntryInfo> requireImages(ArchiveReader reader, Path path) throws IOException {
        List<ArchiveEntryInfo> entries = reader.listImageEntries(path);
        if (entries.isEmpty()) throw new IllegalArgumentException("Archive contains no readable image pages");
        return entries;
    }

    private Path stagingRoot() {
        return properties.basePath().resolve("chapter-imports");
    }

    private Path stagedFile(UUID id, String name) {
        return stagingRoot().resolve(id.toString()).resolve("archive." + extension(name));
    }

    private static void deleteStaged(Path path) {
        try {
            Files.deleteIfExists(path);
            Files.deleteIfExists(path.getParent());
        } catch (IOException ex) {
            log.warn("Could not remove a staged chapter archive", ex);
        }
    }

    private static String safeFilename(String value) {
        String name = value == null ? "" : Normalizer.normalize(value.trim(), Normalizer.Form.NFC);
        if (name.startsWith(".") || name.getBytes(StandardCharsets.UTF_8).length > 240
                || name.matches(".*[/\\\\:*?\"<>|].*") || name.chars().anyMatch(Character::isISOControl)
                || !EXTENSIONS.contains(extension(name))) {
            throw new IllegalArgumentException("Use a valid ZIP, CBZ, RAR, CBR, 7Z or CB7 filename");
        }
        return name;
    }

    private static String extension(String filename) {
        int dot = filename.lastIndexOf('.');
        return dot < 0 ? "" : filename.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    private static void requireNumber(Double value, String label) {
        if (value == null || !Double.isFinite(value) || value < 0) {
            throw new IllegalArgumentException(label + " number must be zero or positive");
        }
    }

    private static String formatNumber(double value) {
        return java.math.BigDecimal.valueOf(value).stripTrailingZeros().toPlainString();
    }

    private static long now() {
        return System.currentTimeMillis();
    }

    private static ResponseStatusException conflict(String reason) {
        return new ResponseStatusException(HttpStatus.CONFLICT, reason);
    }

    private static ResponseStatusException notFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Import target not found");
    }

    public enum Action { ADD, RELINK, REPLACE }
    public record Suggestion(String filename, double volumeNumber, Double chapterNumber) {}
    public record Commit(String filename, Double volumeNumber, Double chapterNumber, boolean confirmPageReset) {}
    public record Job(UUID id, long seriesId, long userId, String originalFilename, Action action, Long targetChapterId,
            Long targetVersion, String status, String checksum, Integer newPages, Integer oldPages, String pageLayout,
            Double suggestedVolume, Double suggestedChapter, Long resultChapterId, String error, Impact impact) {}
    public record Impact(int movedPositions, int movedBookmarks, int archivedPositions, int archivedBookmarks) {
        public boolean requiresConfirmation() {
            return archivedPositions + archivedBookmarks > 0;
        }
    }
}
