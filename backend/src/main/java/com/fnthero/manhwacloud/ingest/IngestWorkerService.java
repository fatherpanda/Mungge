package com.fnthero.manhwacloud.ingest;

import com.fnthero.manhwacloud.archive.ArchiveEntryInfo;
import com.fnthero.manhwacloud.archive.ArchiveReader;
import com.fnthero.manhwacloud.archive.ArchiveReaderFactory;
import com.fnthero.manhwacloud.archive.ThumbnailGenerator;
import com.fnthero.manhwacloud.config.AppProperties;
import com.fnthero.manhwacloud.domain.ChapterEntity;
import com.fnthero.manhwacloud.domain.IngestJobEntity;
import com.fnthero.manhwacloud.domain.LibraryEntity;
import com.fnthero.manhwacloud.metadata.ComicInfoMetadata;
import com.fnthero.manhwacloud.metadata.ComicInfoXmlParser;
import com.fnthero.manhwacloud.metadata.FilenameSeriesParser;
import com.fnthero.manhwacloud.metadata.ParsedFilename;
import com.fnthero.manhwacloud.sse.SseEventPublisher;
import com.fnthero.manhwacloud.storage.StorageLocation;
import com.fnthero.manhwacloud.storage.StorageProvider;
import com.fnthero.manhwacloud.storage.StorageProviderRegistry;
import com.fnthero.manhwacloud.storage.StorageType;
import com.fnthero.manhwacloud.storage.UploadMetadata;
import com.fnthero.manhwacloud.storage.UploadResult;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantLock;
import java.util.stream.Collectors;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/**
 * Orchestrates the 2-Phase Watch Folder Ingest pipeline:
 * 1) SHA-256 checksum & duplicate check (SKIPPED_DUPLICATE)
 * 2) Commit UPLOADING job with planned encrypted UUID
 * 3) Outside DB transaction: archive analysis, ComicInfo.xml, cover thumbnail, storage upload
 * 4) Record UPLOADED -> single DB transaction to commit Series/Volume/Chapter/ChapterPage + DONE
 * 5) Optional source deletion based on library.delete_source_after_ingest
 */
@Service
public class IngestWorkerService {

    private static final Logger log = LoggerFactory.getLogger(IngestWorkerService.class);

    private final IngestPersistenceHelper persistence;
    private final WatchFolderScanner watchFolderScanner;
    private final ArchiveReaderFactory archiveReaderFactory;
    private final ThumbnailGenerator thumbnailGenerator;
    private final ComicInfoXmlParser comicInfoXmlParser;
    private final FilenameSeriesParser filenameSeriesParser;
    private final StorageProviderRegistry storageProviderRegistry;
    private final AppProperties appProperties;
    private final com.fnthero.manhwacloud.domain.LibraryRepository libraryRepository;
    private final LibraryCloudSyncService libraryCloudSyncService;
    private final WatchSourceMarkers watchSourceMarkers;
    private final ChapterCoverFileService coverFiles;
    private final SseEventPublisher sseEventPublisher;
    private final AtomicBoolean scheduledScanRunning = new AtomicBoolean(false);
    private final ConcurrentHashMap<Long, ReentrantLock> libraryScanLocks = new ConcurrentHashMap<>();

    ReentrantLock libraryScanLock(long libraryId) {
        return libraryScanLocks.computeIfAbsent(libraryId, id -> new ReentrantLock());
    }
    private final ExecutorService cleanupExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "manhwa-source-cleanup");
        t.setDaemon(true);
        return t;
    });

    @PreDestroy
    public void shutdown() {
        cleanupExecutor.shutdownNow();
    }

    public IngestWorkerService(
            IngestPersistenceHelper persistence,
            WatchFolderScanner watchFolderScanner,
            ArchiveReaderFactory archiveReaderFactory,
            ThumbnailGenerator thumbnailGenerator,
            ComicInfoXmlParser comicInfoXmlParser,
            FilenameSeriesParser filenameSeriesParser,
            StorageProviderRegistry storageProviderRegistry,
            AppProperties appProperties,
            com.fnthero.manhwacloud.domain.LibraryRepository libraryRepository,
            LibraryCloudSyncService libraryCloudSyncService,
            WatchSourceMarkers watchSourceMarkers,
            ChapterCoverFileService coverFiles,
            SseEventPublisher sseEventPublisher
    ) {
        this.persistence = persistence;
        this.watchFolderScanner = watchFolderScanner;
        this.archiveReaderFactory = archiveReaderFactory;
        this.thumbnailGenerator = thumbnailGenerator;
        this.comicInfoXmlParser = comicInfoXmlParser;
        this.filenameSeriesParser = filenameSeriesParser;
        this.storageProviderRegistry = storageProviderRegistry;
        this.appProperties = appProperties;
        this.libraryRepository = libraryRepository;
        this.libraryCloudSyncService = libraryCloudSyncService;
        this.watchSourceMarkers = watchSourceMarkers;
        this.coverFiles = coverFiles;
        this.sseEventPublisher = sseEventPublisher;
    }

    @Scheduled(fixedDelayString = "${manhwa.ingest.scan-interval-ms:30000}", initialDelayString = "${manhwa.ingest.initial-delay-ms:15000}")
    public void scheduledWatchScan() {
        if (!scheduledScanRunning.compareAndSet(false, true)) {
            return;
        }
        try {
            for (LibraryEntity lib : libraryRepository.findAll()) {
                try {
                    List<String> watchPaths = persistence.getWatchPaths(lib);
                    List<IngestJobEntity> processed = List.of();
                    int regenerated = 0;
                    if (!watchPaths.isEmpty()) {
                        processed = scanAndIngestLibrary(lib.getId());
                        regenerated = regenerateMissingThumbnails(lib.getId());
                    }
                    int synced = "GDRIVE_ENC".equalsIgnoreCase(lib.getDefaultStorageType())
                            ? libraryCloudSyncService.syncLibraryToGDrive(lib.getId())
                            : 0;
                    if (!processed.isEmpty() || regenerated > 0 || synced > 0) {
                        log.info("Scheduled watch scan processed {} file(s), regenerated {} thumbnail(s), synced {} chapter(s) to cloud for library '{}' ({})",
                                processed.size(), regenerated, synced, lib.getName(), watchPaths);
                        publishScanCompleted(Map.of(
                                "libraryId", lib.getId(),
                                "processedCount", processed.size(),
                                "regeneratedThumbnails", regenerated,
                                "syncedToCloud", synced,
                                "scheduled", true
                        ));
                    }
                } catch (Exception e) {
                    log.warn("Scheduled watch scan failed for library '{}': {}", lib.getName(), e.getMessage());
                }
            }
        } finally {
            scheduledScanRunning.set(false);
        }
    }

    public List<IngestJobEntity> scanAndIngestLibrary(long libraryId) throws IOException {
        ReentrantLock lock = libraryScanLock(libraryId);
        if (!lock.tryLock()) {
            log.debug("Skipping scheduled scan for library {}: scan already in progress", libraryId);
            return List.of();
        }
        try {
            LibraryEntity library = persistence.getLibrary(libraryId);
            List<String> watchPaths = persistence.getWatchPaths(library);
            if (watchPaths.isEmpty()) {
                return List.of();
            }
            List<IngestJobEntity> results = scanWatchFolders(library, watchPaths, false);
            persistence.updateLastScannedAt(libraryId, Instant.now().toString());
            return results;
        } finally {
            lock.unlock();
        }
    }

    public List<IngestJobEntity> scanAndIngestLibraryImmediate(long libraryId) throws IOException {
        ReentrantLock lock = libraryScanLock(libraryId);
        lock.lock();
        try {
            return scanImmediately(persistence.getLibrary(libraryId));
        } finally {
            lock.unlock();
        }
    }

    public List<String> getLibraryWatchPaths(long libraryId) {
        return persistence.getWatchPaths(persistence.getLibrary(libraryId));
    }

    public IngestJobEntity retryFailedJob(long libraryId, Path sourceFile) throws IOException {
        ReentrantLock lock = libraryScanLock(libraryId);
        lock.lock();
        try {
            return ingestFile(libraryId, sourceFile);
        } finally {
            lock.unlock();
        }
    }

    public void scanWatchedDirectories(long libraryId, List<Path> directories) {
        ReentrantLock lock = libraryScanLock(libraryId);
        lock.lock();
        try {
            LibraryEntity library = persistence.getLibrary(libraryId);
            List<String> roots = persistence.getWatchPaths(library);
            for (Path directory : directories) {
                if (isWatchedDirectory(directory, roots)) {
                    scanWatchFolders(library, List.of(directory.toString()), true, directory);
                }
            }
        } finally {
            lock.unlock();
        }
    }

    public static boolean isWatchedDirectory(Path directory, List<String> roots) {
        if (!directory.isAbsolute() || !Files.isDirectory(directory)) {
            return false;
        }
        return roots.stream().map(root -> Path.of(root).toAbsolutePath().normalize())
                .anyMatch(root -> directory.startsWith(root) && isInsideRealDirectory(directory, root));
    }

    private static boolean isInsideRealDirectory(Path path, Path directory) {
        try {
            return path.toRealPath().startsWith(directory.toRealPath());
        } catch (IOException e) {
            return false;
        }
    }

    public LibraryScanReport scanLibraryWithReport(long libraryId) {
        ReentrantLock lock = libraryScanLock(libraryId);
        lock.lock();
        try {
            Set<Long> existingSeries = persistence.getSeriesTitles(libraryId).keySet();
            List<IngestJobEntity> jobs = scanImmediately(persistence.getLibrary(libraryId));
            List<LibraryScanReport.Registration> registered = new ArrayList<>();
            List<LibraryScanReport.FileResult> duplicates = new ArrayList<>();
            List<LibraryScanReport.FileResult> failures = new ArrayList<>();
            Map<Long, String> series = persistence.getSeriesTitles(libraryId);
            for (IngestJobEntity job : jobs) {
                switch (job.getStatus()) {
                    case "DONE" -> persistence.findChapterByChecksum(libraryId, job.getOriginalChecksum()).ifPresent(chapter ->
                            registered.add(new LibraryScanReport.Registration(job.getOriginalFilename(), job.getSourcePath(),
                                    chapter.getSeriesId(), series.get(chapter.getSeriesId()), chapter.getId(),
                                    chapter.getTitle(), !existingSeries.contains(chapter.getSeriesId()))));
                    case "SKIPPED_DUPLICATE" -> duplicates.add(scanFileResult(job));
                    case "FAILED" -> failures.add(scanFileResult(job));
                    default -> { }
                }
            }
            long newSeriesCount = registered.stream().filter(LibraryScanReport.Registration::newSeries)
                    .map(LibraryScanReport.Registration::seriesId).distinct().count();
            LibraryScanReport report = new LibraryScanReport(libraryId, jobs.size(), newSeriesCount, registered, duplicates, failures);
            publishScanCompleted(Map.of(
                    "libraryId", libraryId,
                    "processedCount", report.processedCount(),
                    "newSeriesCount", report.newSeriesCount(),
                    "registeredCount", report.registered().size(),
                    "duplicateCount", report.duplicates().size(),
                    "failureCount", report.failures().size(),
                    "scheduled", false
            ));
            return report;
        } finally {
            lock.unlock();
        }
    }

    private List<IngestJobEntity> scanImmediately(LibraryEntity library) {
        long libraryId = library.getId();
        List<String> watchPaths = persistence.getWatchPaths(library);
        List<IngestJobEntity> results = scanWatchFolders(library, watchPaths, true);
        if (!watchPaths.isEmpty()) {
            regenerateMissingThumbnails(libraryId);
        }
        if ("GDRIVE_ENC".equalsIgnoreCase(library.getDefaultStorageType())) {
            libraryCloudSyncService.syncLibraryToGDrive(libraryId);
        }
        persistence.updateLastScannedAt(libraryId, Instant.now().toString());
        return results;
    }

    private List<IngestJobEntity> scanWatchFolders(LibraryEntity library, List<String> watchPaths, boolean immediate) {
        return scanWatchFolders(library, watchPaths, immediate, null);
    }

    private List<IngestJobEntity> scanWatchFolders(LibraryEntity library, List<String> watchPaths,
            boolean immediate, Path restrictToDirectory) {
        List<IngestJobEntity> results = new ArrayList<>();
        Set<Path> candidates = new LinkedHashSet<>();
        for (String watchPath : watchPaths) {
            try {
                Path folder = Path.of(watchPath);
                if (!Files.isDirectory(folder)) {
                    throw new IOException("감시 폴더를 열 수 없습니다.");
                }
                candidates.addAll(immediate ? watchFolderScanner.scanImmediateFiles(folder)
                        : watchFolderScanner.scanReadyFiles(folder));
            } catch (IOException | RuntimeException e) {
                results.add(failedScanEntry(library.getId(), watchPath, watchPath, e));
            }
        }
        for (Path file : candidates) {
            if (restrictToDirectory != null && !isInsideRealDirectory(file, restrictToDirectory)) {
                continue;
            }
            try {
                processWatchSource(library, file).ifPresent(results::add);
            } catch (IOException | RuntimeException e) {
                results.add(failedScanEntry(library.getId(), file.getFileName().toString(), file.toString(), e));
            }
        }
        refreshWatchedCovers(library, watchPaths);
        return results;
    }

    private void refreshWatchedCovers(LibraryEntity library, List<String> scanPaths) {
        if (scanPaths.isEmpty()) {
            return;
        }
        List<String> watchPaths = persistence.getWatchPaths(library);
        Set<Long> captured = new HashSet<>();
        for (var source : persistence.getCompletedChapterSources(library.getId())) {
            if (captured.contains(source.getChapterId())) {
                continue;
            }
            Path archive = Path.of(source.getSourcePath()).toAbsolutePath().normalize();
            Path parent = archive.getParent();
            if (parent != null && isWatchedDirectory(parent, scanPaths)
                    && captureCover(library, source.getChapterId(), archive, resolveRelativeDirPath(watchPaths, archive))) {
                captured.add(source.getChapterId());
            }
        }
    }

    private boolean captureCover(LibraryEntity library, long chapterId, Path archive, String relativeDirectory) {
        try {
            boolean captured = coverFiles.capture(chapterId, library.getId(), archive);
            if (captured && "GDRIVE_ENC".equalsIgnoreCase(library.getDefaultStorageType())) {
                coverFiles.syncToDrive(chapterId, library.getId(), () -> relativeDirectory);
            }
            return captured;
        } catch (IOException | RuntimeException e) {
            log.warn("Could not synchronize cover beside {}: {}", archive, e.getMessage());
            return false;
        }
    }

    private IngestJobEntity failedScanEntry(long libraryId, String name, String path, Exception error) {
        String reason = error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage();
        log.warn("Scan failed for '{}': {}", path, reason);
        IngestJobEntity job = new IngestJobEntity();
        job.setLibraryId(libraryId);
        job.setOriginalFilename(name);
        job.setSourcePath(path);
        job.setStatus("FAILED");
        job.setErrorMessage(reason);
        return job;
    }

    private void publishScanCompleted(Map<String, Object> summary) {
        try {
            sseEventPublisher.publishToAdmins("ingest.scan.completed", summary);
        } catch (RuntimeException e) {
            log.debug("Failed to publish ingest.scan.completed SSE event: {}", e.getMessage());
        }
    }

    private static LibraryScanReport.FileResult scanFileResult(IngestJobEntity job) {
        return new LibraryScanReport.FileResult(job.getOriginalFilename(), job.getSourcePath(), job.getErrorMessage());
    }

    private Optional<IngestJobEntity> processWatchSource(LibraryEntity library, Path file) throws IOException {
        Path source = file.toAbsolutePath().normalize();
        if (watchSourceMarkers.isUnchangedRestoration(library.getId(), source)) {
            return Optional.empty();
        }
        if (!watchSourceMarkers.hasMarker(source) && persistence.isTrackedLocalPath(library.getId(), source.toString())) {
            deleteAlreadyIngestedWatchSourceIfSafe(library, source, null);
            return Optional.empty();
        }
        return Optional.of(ingestFile(library.getId(), source));
    }

    public int regenerateMissingThumbnails(long libraryId) {
        int regenerated = 0;
        List<com.fnthero.manhwacloud.domain.ChapterEntity> chapters = persistence.findChaptersByLibraryId(libraryId);
        for (com.fnthero.manhwacloud.domain.ChapterEntity chapter : chapters) {
            if (chapter.isCoverLocked() || (chapter.getCoverPath() != null && !chapter.getCoverPath().isBlank())) {
                continue;
            }
            if (!"LOCAL".equalsIgnoreCase(chapter.getStorageType()) || chapter.getLocalPath() == null) {
                continue;
            }
            Path localRoot = appProperties.localStorageDir().toAbsolutePath().normalize();
            Path archivePath = localRoot.resolve(chapter.getLocalPath()).normalize();
            if (!archivePath.startsWith(localRoot) || !Files.exists(archivePath)) {
                continue;
            }
            try {
                ArchiveReader reader = archiveReaderFactory.getReader(archivePath);
                List<ArchiveEntryInfo> entries = reader.listImageEntries(archivePath);
                if (entries.isEmpty()) {
                    continue;
                }
                String coverRelativePath = generateCoverThumbnail(libraryId, reader, archivePath, entries.get(0));
                if (coverRelativePath != null) {
                    persistence.updateMissingCoverPaths(chapter.getId(), coverRelativePath);
                    regenerated++;
                }
            } catch (Exception e) {
                log.warn("Failed to regenerate thumbnail for chapter {}: {}", chapter.getId(), e.getMessage());
            }
        }
        return regenerated;
    }

    public IngestJobEntity ingestFile(long libraryId, Path sourceFile) throws IOException {
        LibraryEntity library = persistence.getLibrary(libraryId);
        Path normalizedSource = sourceFile.toAbsolutePath().normalize();
        String originalFilename = normalizedSource.getFileName().toString();
        BasicFileAttributes originalAttributes = Files.readAttributes(normalizedSource, BasicFileAttributes.class);
        String checksum = computeSha256(normalizedSource);

        // Phase 1: Library-scoped deduplication
        Optional<ChapterEntity> existing = persistence.findChapterByChecksum(libraryId, checksum);
        if (existing.isPresent()) {
            deleteMatchedWatchSource(library, normalizedSource, existing.get(), checksum, originalAttributes);
            return persistence.recordSkippedDuplicate(libraryId, normalizedSource.toString(), originalFilename, checksum);
        }

        // Phase 2a: Commit UPLOADING state (only plan encrypted UUID for cloud storage)
        boolean isCloudStorage = "GDRIVE_ENC".equalsIgnoreCase(library.getDefaultStorageType());
        String plannedEncryptedName = isCloudStorage ? UUID.randomUUID() + ".enc" : null;
        IngestJobEntity job = persistence.createUploadingJob(
                libraryId,
                normalizedSource.toString(),
                originalFilename,
                checksum,
                plannedEncryptedName
        );

        StorageProvider storageProvider = null;
        UploadResult uploadResult = null;
        boolean dbCommitted = false;

        try {
            // Phase 2b: External I/O outside any DB transaction
            ArchiveReader reader = archiveReaderFactory.getReader(normalizedSource);
            List<ArchiveEntryInfo> imageEntries = reader.listImageEntries(normalizedSource);
            if (imageEntries.isEmpty()) {
                throw new IOException("Archive contains no readable image pages: " + originalFilename);
            }
            watchSourceMarkers.removeMarker(normalizedSource);

            ComicInfoMetadata comicInfo = null;
            Optional<byte[]> comicInfoBytes = reader.readComicInfoXml(normalizedSource);
            if (comicInfoBytes.isPresent()) {
                comicInfo = comicInfoXmlParser.parse(comicInfoBytes.get());
            }

            ParsedFilename parsedFilename = filenameSeriesParser.parse(originalFilename);
            String coverRelativePath = generateCoverThumbnail(libraryId, reader, normalizedSource, imageEntries.get(0));

            long fileSize = Files.size(normalizedSource);
            String fileFormat = detectFileFormat(originalFilename);

            storageProvider = storageProviderRegistry.getProvider(library.getDefaultStorageType());
            List<String> watchPaths = persistence.getWatchPaths(library);
            String relativeDirPath = resolveRelativeDirPath(watchPaths, normalizedSource);
            UploadMetadata uploadMetadata = new UploadMetadata(
                    libraryId,
                    originalFilename,
                    checksum,
                    plannedEncryptedName,
                    plannedEncryptedName != null ? plannedEncryptedName.getBytes(StandardCharsets.UTF_8) : null,
                    relativeDirPath
            );
            uploadResult = storageProvider.upload(normalizedSource, uploadMetadata);

            // Phase 2c: Record UPLOADED, then commit domain hierarchy + DONE in single DB transaction
            persistence.markUploaded(job.getId(), uploadResult);
            IngestJobEntity completedJob = persistence.commitIngestedChapter(
                    job.getId(),
                    library,
                    resolveWebtoonFolder(library, watchPaths, normalizedSource),
                    originalFilename,
                    checksum,
                    fileSize,
                    fileFormat,
                    uploadResult,
                    parsedFilename,
                    comicInfo,
                    imageEntries,
                    coverRelativePath
            );
            dbCommitted = true;

            persistence.findChapterByChecksum(libraryId, checksum)
                    .ifPresent(chapter -> captureCover(library, chapter.getId(), normalizedSource, relativeDirPath));

            if (library.isDeleteSourceAfterIngest()) {
                if (uploadResult.storageType() == StorageType.GDRIVE_ENC
                        && uploadResult.gdriveFileId() != null && !uploadResult.gdriveFileId().isBlank()) {
                    deleteUploadedWatchSource(normalizedSource, originalAttributes);
                } else if (uploadResult.storageType() == StorageType.LOCAL) {
                    Files.deleteIfExists(normalizedSource);
                }
            } else if ("GDRIVE_ENC".equalsIgnoreCase(library.getDefaultStorageType())) {
                persistence.findChaptersByLibraryId(libraryId).stream()
                        .filter(ch -> checksum.equals(ch.getOriginalChecksum()))
                        .findFirst()
                        .ifPresent(ch -> persistence.markChapterCachedAtPath(ch.getId(), normalizedSource.toString()));
            }
            return completedJob;
        } catch (Exception e) {
            if (!dbCommitted && storageProvider != null && uploadResult != null) {
                try {
                    storageProvider.delete(new StorageLocation(uploadResult.storageType(), uploadResult.localPath(),
                            uploadResult.gdriveFileId(), uploadResult.encryptedName(), uploadResult.keyId(), null));
                } catch (Exception cleanupEx) {
                    log.warn("Failed to remove an uncommitted ingest object for job {}", job.getId(), cleanupEx);
                }
            }
            persistence.markFailed(job.getId(), e.getMessage());
            if (e instanceof IOException ioe) {
                throw ioe;
            }
            throw new IOException("Ingest failed for " + originalFilename + ": " + e.getMessage(), e);
        }
    }

    @EventListener(ApplicationReadyEvent.class)
    public void recoverIncompleteJobsOnStartup() {
        try {
            int recovered = recoverIncompleteJobs();
            if (recovered > 0) {
                log.info("Recovered {} incomplete ingest job(s) on application startup", recovered);
            }
        } catch (Exception e) {
            log.warn("Failed to recover incomplete ingest jobs on startup: {}", e.getMessage());
        }
    }

    public int recoverIncompleteJobs() {
        return persistence.recoverIncompleteJobs();
    }

    /**
     * Triggers asynchronous cleanup of watch-folder source files that were already ingested
     * when `deleteSourceAfterIngest` is later enabled on a library.
     */
    public void cleanupIngestedWatchSourcesAsync(long libraryId) {
        cleanupExecutor.execute(() -> {
            try {
                int deleted = cleanupIngestedWatchSources(libraryId);
                if (deleted > 0) {
                    log.info("Cleaned up {} already-ingested watch source file(s) for library {}", deleted, libraryId);
                }
            } catch (Exception e) {
                log.warn("Watch source cleanup failed for library {}: {}", libraryId, e.getMessage());
            }
        });
    }

    public int cleanupIngestedWatchSources(long libraryId) throws IOException {
        ReentrantLock lock = libraryScanLock(libraryId);
        lock.lock();
        try {
            LibraryEntity library = persistence.getLibrary(libraryId);
            if (!library.isDeleteSourceAfterIngest()) {
                return 0;
            }
            List<String> watchPaths = persistence.getWatchPaths(library);
            if (watchPaths.isEmpty()) {
                return 0;
            }
            int deletedCount = 0;
            for (String watchPath : watchPaths) {
                List<Path> files = watchFolderScanner.scanImmediateFiles(Path.of(watchPath));
                for (Path file : files) {
                    Path normalized = file.toAbsolutePath().normalize();
                    if (watchSourceMarkers.isUnchangedRestoration(libraryId, normalized)) {
                        continue;
                    }
                    String checksum = persistence.isTrackedLocalPath(libraryId, normalized.toString())
                            ? null : computeSha256(normalized);
                    if (deleteAlreadyIngestedWatchSourceIfSafe(library, normalized, checksum)) {
                        deletedCount++;
                    }
                }
            }
            return deletedCount;
        } finally {
            lock.unlock();
        }
    }

    public List<CleanupTarget> previewWatchCleanup(Long libraryId, List<String> watchPaths) throws IOException {
        Map<String, ChapterEntity> existing = libraryId == null ? Map.of() : persistence.findChaptersByLibraryId(libraryId)
                .stream().collect(Collectors.toMap(ChapterEntity::getOriginalChecksum, chapter -> chapter));
        Set<Path> candidates = new LinkedHashSet<>();
        for (String watchPath : watchPaths) {
            candidates.addAll(watchFolderScanner.listArchives(Path.of(watchPath)));
        }
        List<CleanupTarget> targets = new ArrayList<>();
        Path localStorageRoot = appProperties.localStorageDir().toAbsolutePath().normalize();
        for (Path source : candidates) {
            if (source.startsWith(localStorageRoot) || !Files.isRegularFile(source)) {
                continue;
            }
            ChapterEntity chapter = existing.isEmpty() ? null : existing.get(computeSha256(source));
            if (chapter == null) {
                targets.add(CleanupTarget.from(source, "AFTER_INGEST"));
            } else if (!watchSourceMarkers.protectsMatchedSource(libraryId, source, chapter.getId())
                    && (hasSeparateLocalCopy(source, chapter, localStorageRoot)
                        || (isConfirmedCloudUpload(chapter) && watchSourceMarkers.canLeaveMarker(source)))) {
                targets.add(CleanupTarget.from(source, "READY"));
            }
        }
        return targets;
    }

    public record CleanupTarget(String fileName, String sourcePath, long size, String status) {
        static CleanupTarget from(Path source, String status) throws IOException {
            return new CleanupTarget(source.getFileName().toString(), source.toString(), Files.size(source), status);
        }
    }

    private boolean deleteAlreadyIngestedWatchSourceIfSafe(
            LibraryEntity library,
            Path normalizedSource,
            String checksumOrNull
    ) throws IOException {
        if (!library.isDeleteSourceAfterIngest() || !Files.isRegularFile(normalizedSource)) {
            return false;
        }
        Optional<ChapterEntity> matchOpt = checksumOrNull == null
                ? persistence.findChaptersByLibraryId(library.getId()).stream()
                        .filter(ch -> normalizedSource.toString().equals(ch.getLocalPath()))
                        .findFirst()
                : persistence.findChapterByChecksum(library.getId(), checksumOrNull);
        if (matchOpt.isEmpty()) {
            return false;
        }
        return deleteMatchedWatchSource(library, normalizedSource, matchOpt.get(), checksumOrNull,
                Files.readAttributes(normalizedSource, BasicFileAttributes.class));
    }

    private boolean deleteMatchedWatchSource(
            LibraryEntity library, Path normalizedSource, ChapterEntity chapter, String checksumOrNull,
            BasicFileAttributes originalAttributes
    ) throws IOException {
        if (!Files.isRegularFile(normalizedSource)) {
            return false;
        }
        Path localStorageRoot = appProperties.localStorageDir().toAbsolutePath().normalize();
        if (normalizedSource.startsWith(localStorageRoot)) {
            return false;
        }
        boolean uploaded = isConfirmedCloudUpload(chapter);
        if (checksumOrNull != null || uploaded || watchSourceMarkers.hasMarker(normalizedSource)) {
            String checksum = checksumOrNull == null ? computeSha256(normalizedSource) : checksumOrNull;
            if (!checksum.equals(chapter.getOriginalChecksum())
                    || watchSourceMarkers.keepRestoredSource(library.getId(), normalizedSource, chapter.getId(),
                            originalAttributes)) {
                return false;
            }
        }
        if (!library.isDeleteSourceAfterIngest()) {
            return false;
        }
        if ("GDRIVE_ENC".equalsIgnoreCase(chapter.getStorageType())) {
            if (!uploaded) {
                return false;
            }
            boolean deleted = deleteUploadedWatchSource(normalizedSource, originalAttributes);
            if (deleted && normalizedSource.toString().equals(chapter.getLocalPath())) {
                persistence.clearChapterCacheIfPathMatches(chapter.getId(), normalizedSource.toString());
            }
            return deleted;
        }

        return hasSeparateLocalCopy(normalizedSource, chapter, localStorageRoot) && Files.deleteIfExists(normalizedSource);
    }

    private static boolean hasSeparateLocalCopy(Path source, ChapterEntity chapter, Path localStorageRoot) {
        if ("LOCAL".equalsIgnoreCase(chapter.getStorageType())
                && chapter.getLocalPath() != null
                && !chapter.getLocalPath().isBlank()) {
            Path storedPath = Path.of(chapter.getLocalPath());
            Path resolvedStored = storedPath.isAbsolute()
                    ? storedPath.normalize()
                    : localStorageRoot.resolve(storedPath).normalize();
            return !resolvedStored.equals(source) && Files.isRegularFile(resolvedStored);
        }
        return false;
    }

    private static boolean isConfirmedCloudUpload(ChapterEntity chapter) {
        return "GDRIVE_ENC".equalsIgnoreCase(chapter.getStorageType())
                && chapter.getGdriveFileId() != null && !chapter.getGdriveFileId().isBlank();
    }

    private boolean deleteUploadedWatchSource(Path source, BasicFileAttributes originalAttributes) {
        try {
            return watchSourceMarkers.deleteUploadedSource(source, originalAttributes);
        } catch (IOException e) {
            log.warn("Could not clean up uploaded watch source {}: {}", source, e.getMessage());
            return false;
        }
    }

    String generateCoverThumbnail(
            long libraryId,
            ArchiveReader reader,
            Path archivePath,
            ArchiveEntryInfo firstPage
    ) {
        try {
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            reader.extractEntry(archivePath, firstPage.entryName(), baos);
            String ext = thumbnailGenerator.isCwebpAvailable() ? ".webp" : ".jpg";
            String relativePath = "lib-" + libraryId + "/" + UUID.randomUUID() + ext;
            Path targetPath = appProperties.thumbnailsDir().resolve(relativePath);
            thumbnailGenerator.generateThumbnail(new ByteArrayInputStream(baos.toByteArray()), targetPath);
            return relativePath;
        } catch (Exception e) {
            log.warn("Cover thumbnail generation failed for {}: {}", archivePath.getFileName(), e.getMessage());
            return null;
        }
    }

    private static String resolveRelativeDirPath(List<String> watchPaths, Path sourceFile) {
        if (watchPaths == null || watchPaths.isEmpty() || sourceFile == null) {
            return null;
        }
        Path parentDir = sourceFile.toAbsolutePath().normalize().getParent();
        if (parentDir == null) {
            return null;
        }
        for (String watchPath : watchPaths) {
            if (watchPath == null || watchPath.isBlank()) {
                continue;
            }
            Path watchRoot = Path.of(watchPath).toAbsolutePath().normalize();
            if (parentDir.startsWith(watchRoot) && !parentDir.equals(watchRoot)) {
                return watchRoot.relativize(parentDir).toString().replace('\\', '/');
            }
        }
        return null;
    }

    private static Path resolveWebtoonFolder(LibraryEntity library, List<String> watchPaths, Path sourceFile) {
        if (!"WEBTOON".equalsIgnoreCase(library.getType()) || !"AUTO_SERIES".equalsIgnoreCase(library.getGroupingMode())) {
            return null;
        }
        return watchPaths.stream()
                .map(path -> Path.of(path).toAbsolutePath().normalize())
                .filter(sourceFile::startsWith)
                .max(Comparator.comparingInt(Path::getNameCount))
                .filter(root -> sourceFile.getNameCount() > root.getNameCount() + 1)
                .map(root -> root.resolve(sourceFile.getName(root.getNameCount())))
                .orElse(null);
    }

    static String detectFileFormat(String filename) {
        String lower = filename.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".cbr") || lower.endsWith(".rar")) {
            return "CBR";
        }
        if (lower.endsWith(".cb7") || lower.endsWith(".7z")) {
            return "CB7";
        }
        return "CBZ";
    }

    static String computeSha256(Path file) throws IOException {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[64 * 1024];
            try (InputStream in = Files.newInputStream(file)) {
                int read;
                while ((read = in.read(buffer)) != -1) {
                    md.update(buffer, 0, read);
                }
            }
            return HexFormat.of().formatHex(md.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 algorithm not available", e);
        }
    }
}
