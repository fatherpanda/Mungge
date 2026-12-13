package com.fnthero.manhwacloud.cache;

import com.fnthero.manhwacloud.config.AppProperties;
import com.fnthero.manhwacloud.domain.ChapterEntity;
import com.fnthero.manhwacloud.domain.ChapterRepository;
import com.fnthero.manhwacloud.domain.LibraryEntity;
import com.fnthero.manhwacloud.ingest.ChapterCoverFileService;
import com.fnthero.manhwacloud.ingest.IngestPersistenceHelper;
import com.fnthero.manhwacloud.storage.StorageLocation;
import com.fnthero.manhwacloud.storage.StorageProvider;
import com.fnthero.manhwacloud.storage.StorageProviderRegistry;
import com.fnthero.manhwacloud.storage.StorageType;
import com.google.common.util.concurrent.Striped;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.FileStore;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReadWriteLock;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/**
 * On-demand Read-Through chapter cache resolver backed by Guava Striped<ReadWriteLock>(512),
 * disk-truth self-healing (`Files.exists`), min-free-space protection, debounced `last_accessed_at`
 * batch flush, and bounded asynchronous next-chapter prefetching.
 */
@Service
public class ChapterCacheResolver {

    private static final int LOCK_STRIPES = 512;
    private static final long BYTES_PER_GB = 1024L * 1024L * 1024L;

    private final Striped<ReadWriteLock> chapterLocks = Striped.readWriteLock(LOCK_STRIPES);
    private final ConcurrentHashMap<Long, Instant> lastAccessedMap = new ConcurrentHashMap<>();
    private final Set<Long> inFlightPrefetches = ConcurrentHashMap.newKeySet();
    private final ThreadPoolExecutor prefetchExecutor = new ThreadPoolExecutor(
            1,
            2,
            60L,
            TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(10),
            r -> {
                Thread t = new Thread(r, "manhwa-prefetch");
                t.setDaemon(true);
                return t;
            },
            new ThreadPoolExecutor.AbortPolicy()
    );

    private final ChapterRepository chapterRepository;
    private final StorageProviderRegistry storageProviderRegistry;
    private final AppProperties appProperties;
    private final ObjectProvider<CacheEvictionScheduler> evictionSchedulerProvider;
    private final ChapterDownloadTracker downloadTracker;
    private final ObjectProvider<IngestPersistenceHelper> ingestPersistenceProvider;
    private final ChapterCoverFileService coverFiles;

    public ChapterCacheResolver(
            ChapterRepository chapterRepository,
            StorageProviderRegistry storageProviderRegistry,
            AppProperties appProperties,
            ObjectProvider<CacheEvictionScheduler> evictionSchedulerProvider
    ) {
        this(
                chapterRepository,
                storageProviderRegistry,
                appProperties,
                evictionSchedulerProvider,
                new ChapterDownloadTracker(),
                null,
                null
        );
    }

    public ChapterCacheResolver(
            ChapterRepository chapterRepository,
            StorageProviderRegistry storageProviderRegistry,
            AppProperties appProperties,
            ObjectProvider<CacheEvictionScheduler> evictionSchedulerProvider,
            ChapterDownloadTracker downloadTracker
    ) {
        this(
                chapterRepository,
                storageProviderRegistry,
                appProperties,
                evictionSchedulerProvider,
                downloadTracker,
                null,
                null
        );
    }

    @Autowired
    public ChapterCacheResolver(
            ChapterRepository chapterRepository,
            StorageProviderRegistry storageProviderRegistry,
            AppProperties appProperties,
            ObjectProvider<CacheEvictionScheduler> evictionSchedulerProvider,
            ChapterDownloadTracker downloadTracker,
            ObjectProvider<IngestPersistenceHelper> ingestPersistenceProvider,
            ChapterCoverFileService coverFiles
    ) {
        this.chapterRepository = chapterRepository;
        this.storageProviderRegistry = storageProviderRegistry;
        this.appProperties = appProperties;
        this.evictionSchedulerProvider = evictionSchedulerProvider;
        this.downloadTracker = downloadTracker;
        this.ingestPersistenceProvider = ingestPersistenceProvider;
        this.coverFiles = coverFiles;
    }

    @PreDestroy
    public void shutdown() {
        flushLastAccessedBatch();
        prefetchExecutor.shutdownNow();
    }

    public ReadWriteLock getChapterLock(long chapterId) {
        return chapterLocks.get(chapterId);
    }

    public Path resolveCachePath(long chapterId, String fileFormat) {
        return chapterRepository.findById(chapterId)
                .map(this::resolveChapterFilePath)
                .orElseGet(() -> {
                    String ext = (fileFormat != null && !fileFormat.isBlank())
                            ? "." + fileFormat.toLowerCase(Locale.ROOT)
                            : ".cbz";
                    return appProperties.localStorageDir().resolve("chapter-" + chapterId + ext).normalize();
                });
    }

    /**
     * Resolves the canonical on-disk path for a chapter:
     * 1) Explicit `localPath` (absolute path or relative to `localStorageDir`)
     * 2) For `GDRIVE_ENC` without an existing `localPath`: dedicated cache directory
     *    `cacheDir/lib-{libraryId}/ch-{chapterId}-{originalFilename}` (isolated from watch folders)
     * 3) For `LOCAL`: watch folder or fallback under `localStorageDir/lib-{libraryId}/{originalFilename}`
     */
    public Path resolveChapterFilePath(ChapterEntity chapter) {
        if (chapter.getLocalPath() != null && !chapter.getLocalPath().isBlank()) {
            Path p = Path.of(chapter.getLocalPath());
            return p.isAbsolute()
                    ? p.normalize()
                    : appProperties.localStorageDir().resolve(p).normalize();
        }
        if ("GDRIVE_ENC".equalsIgnoreCase(chapter.getStorageType())) {
            return resolveCloudCachePath(chapter);
        }
        String filename = archiveFilename(chapter);
        IngestPersistenceHelper persistence = ingestPersistenceProvider != null
                ? ingestPersistenceProvider.getIfAvailable()
                : null;
        if (persistence != null && chapter.getLibraryId() != null) {
            try {
                LibraryEntity library = persistence.getLibrary(chapter.getLibraryId());
                List<String> watchPaths = persistence.getWatchPaths(library);
                if (!watchPaths.isEmpty()) {
                    Path watchRoot = Path.of(watchPaths.get(0)).toAbsolutePath().normalize();
                    String relativeDir = persistence.resolveRelativeDirPathForChapter(library, chapter);
                    Path targetDir = (relativeDir != null && !relativeDir.isBlank())
                            ? watchRoot.resolve(relativeDir).normalize()
                            : watchRoot;
                    if (targetDir.startsWith(watchRoot)) {
                        return targetDir.resolve(filename);
                    }
                }
            } catch (Exception ignored) {
                // Fallback to localStorageDir
            }
        }
        long libId = chapter.getLibraryId() != null ? chapter.getLibraryId() : 0L;
        return appProperties.localStorageDir().resolve("lib-" + libId).resolve(filename).normalize();
    }

    public Path resolveCloudCachePath(ChapterEntity chapter) {
        String filename = archiveFilename(chapter);
        long libId = chapter.getLibraryId() != null ? chapter.getLibraryId() : 0L;
        return appProperties.cacheDir()
                .toAbsolutePath()
                .normalize()
                .resolve("lib-" + libId)
                .resolve("ch-" + chapter.getId() + (chapter.getContentVersion() > 1 ? "-v" + chapter.getContentVersion() : "") + "-" + filename)
                .normalize();
    }

    private static String archiveFilename(ChapterEntity chapter) {
        String filename = chapter.getOriginalFilename();
        if (filename == null || filename.isBlank()) {
            return "chapter-" + chapter.getId() + ".cbz";
        }

        Path basename = Path.of(filename).getFileName();
        if (basename == null || !filename.equals(basename.toString()) || ".".equals(filename) || "..".equals(filename)) {
            throw new IllegalStateException("Invalid archive filename for chapter " + chapter.getId());
        }
        return filename;
    }

    public <T> T withCachedChapter(long chapterId, CheckedPathFunction<T> reader) throws IOException {
        ReadWriteLock rwLock = getChapterLock(chapterId);
        Lock readLock = rwLock.readLock();
        Lock writeLock = rwLock.writeLock();

        // Fast path: ReadLock + Files.exists() as primary source of truth
        readLock.lock();
        try {
            ChapterEntity chapter = chapterRepository.findById(chapterId)
                    .orElseThrow(() -> new IllegalArgumentException("Chapter not found: " + chapterId));
            Path targetPath = resolveChapterFilePath(chapter);
            if (Files.isRegularFile(targetPath)) {
                lastAccessedMap.put(chapterId, Instant.now());
                return reader.apply(targetPath);
            }
        } finally {
            readLock.unlock();
        }

        // Slow path: Cache miss -> WriteLock + Double-Check + Download -> Downgrade to ReadLock
        writeLock.lock();
        boolean readLockAcquired = false;
        Path effectivePath;
        try {
            ChapterEntity chapter = chapterRepository.findById(chapterId)
                    .orElseThrow(() -> new IllegalArgumentException("Chapter not found: " + chapterId));
            effectivePath = resolveChapterFilePath(chapter);
            if (!Files.isRegularFile(effectivePath)) {
                if ("GDRIVE_ENC".equalsIgnoreCase(chapter.getStorageType())) {
                    effectivePath = resolveCloudCachePath(chapter);
                }
                if (!Files.isRegularFile(effectivePath)) {
                    ensureFreeSpaceBeforeDownload();
                    downloadIntoCache(chapter, effectivePath);
                } else if (coverFiles != null) {
                    coverFiles.restoreBeside(chapterId, effectivePath);
                }
                if ("GDRIVE_ENC".equalsIgnoreCase(chapter.getStorageType())) {
                    chapter.setLocalPath(effectivePath.toAbsolutePath().normalize().toString());
                }
                markChapterCached(chapter);
            }
            // Lock downgrade: acquire readLock while holding writeLock
            readLock.lock();
            readLockAcquired = true;
        } finally {
            writeLock.unlock();
        }

        try {
            lastAccessedMap.put(chapterId, Instant.now());
            return reader.apply(effectivePath);
        } finally {
            if (readLockAcquired) {
                readLock.unlock();
            }
        }
    }

    public ChapterEntity setChapterPinned(long chapterId, boolean pinned) throws IOException {
        Lock writeLock = getChapterLock(chapterId).writeLock();
        writeLock.lock();
        try {
            ChapterEntity chapter = chapterRepository.findById(chapterId)
                    .orElseThrow(() -> new IllegalArgumentException("Chapter not found: " + chapterId));
            if (pinned) {
                Path targetPath = resolveChapterFilePath(chapter);
                if (!Files.isRegularFile(targetPath) && "GDRIVE_ENC".equalsIgnoreCase(chapter.getStorageType())) {
                    targetPath = resolveCloudCachePath(chapter);
                }
                if (!Files.isRegularFile(targetPath)) {
                    downloadIntoCache(chapter, targetPath);
                } else if (coverFiles != null) {
                    coverFiles.restoreBeside(chapterId, targetPath);
                }
                if ("GDRIVE_ENC".equalsIgnoreCase(chapter.getStorageType())) {
                    chapter.setLocalPath(targetPath.toAbsolutePath().normalize().toString());
                }
                String now = Instant.now().toString();
                chapter.setCached(true);
                chapter.setPinned(true);
                if (chapter.getCachedAt() == null) {
                    chapter.setCachedAt(now);
                }
                chapter.setLastAccessedAt(now);
            } else {
                chapter.setPinned(false);
            }
            return chapterRepository.save(chapter);
        } finally {
            writeLock.unlock();
        }
    }

    public void restoreChapterLocally(long chapterId) throws IOException {
        Lock writeLock = getChapterLock(chapterId).writeLock();
        writeLock.lock();
        try {
            setChapterPinned(chapterId, true);
            if (coverFiles != null) {
                coverFiles.keepChapterLocally(chapterId);
            }
        } finally {
            writeLock.unlock();
        }
    }

    public void removeCachedCoverFiles(Path archive) throws IOException {
        if (coverFiles != null) {
            coverFiles.removeManagedCopies(archive);
        }
    }

    public List<StorageLocation> collectCoverDeleteTargets(long chapterId, boolean deleteRemote) {
        return coverFiles != null ? coverFiles.collectDeleteTargets(chapterId, deleteRemote) : List.of();
    }

    public List<StorageLocation> collectCoverDeleteTargets(List<Long> chapterIds, boolean deleteRemote) {
        return coverFiles != null ? coverFiles.collectDeleteTargets(chapterIds, deleteRemote) : List.of();
    }

    public void deleteCoverLocations(List<StorageLocation> locations) {
        if (coverFiles != null && locations != null && !locations.isEmpty()) {
            coverFiles.deleteLocations(locations);
        }
    }

    public void deleteCoverFiles(long chapterId, boolean deleteRemote) {
        if (coverFiles != null) {
            coverFiles.delete(chapterId, deleteRemote);
        }
    }

    public void prefetchNextChapter(long currentChapterId) {
        ChapterEntity current = chapterRepository.findById(currentChapterId).orElse(null);
        if (current == null) {
            return;
        }
        List<ChapterEntity> seriesChapters = chapterRepository.findBySeriesIdOrderByChapterNumberAsc(current.getSeriesId());
        Long nextChapterId = null;
        for (int i = 0; i < seriesChapters.size() - 1; i++) {
            if (seriesChapters.get(i).getId().equals(currentChapterId)) {
                nextChapterId = seriesChapters.get(i + 1).getId();
                break;
            }
        }
        if (nextChapterId == null) {
            return;
        }
        prefetchChapterAsync(nextChapterId);
    }

    public void prefetchChapterAsync(long targetChapterId) {
        if (!inFlightPrefetches.add(targetChapterId)) {
            return;
        }
        try {
            prefetchExecutor.execute(() -> {
                try {
                    withCachedChapter(targetChapterId, path -> null);
                } catch (Exception ignored) {
                    // Best-effort prefetch
                } finally {
                    inFlightPrefetches.remove(targetChapterId);
                }
            });
        } catch (RejectedExecutionException ignored) {
            inFlightPrefetches.remove(targetChapterId);
        }
    }

    @Scheduled(fixedDelay = 120_000L)
    public void flushLastAccessedBatch() {
        if (lastAccessedMap.isEmpty()) {
            return;
        }
        Map<Long, Instant> snapshot = Map.copyOf(lastAccessedMap);
        for (Map.Entry<Long, Instant> entry : snapshot.entrySet()) {
            Long chapterId = entry.getKey();
            Instant accessedAt = entry.getValue();
            lastAccessedMap.remove(chapterId, accessedAt);
            chapterRepository.findById(chapterId).ifPresent(ch -> {
                ch.setLastAccessedAt(accessedAt.toString());
                chapterRepository.save(ch);
            });
        }
    }

    private void ensureFreeSpaceBeforeDownload() throws IOException {
        Path cacheRoot = appProperties.cacheDir();
        Files.createDirectories(cacheRoot);
        long minFreeBytes = (long) appProperties.cache().minFreeGb() * BYTES_PER_GB;
        FileStore store = Files.getFileStore(cacheRoot);
        if (store.getUsableSpace() < minFreeBytes) {
            CacheEvictionScheduler evictionScheduler = evictionSchedulerProvider.getIfAvailable();
            if (evictionScheduler != null) {
                evictionScheduler.evictByLruToTarget();
            }
        }
    }

    public ChapterDownloadTracker.DownloadStatusDto getDownloadStatus(long chapterId) {
        ChapterEntity chapter = chapterRepository.findById(chapterId)
                .orElseThrow(() -> new IllegalArgumentException("Chapter not found: " + chapterId));
        Path targetPath = resolveChapterFilePath(chapter);
        if (Files.isRegularFile(targetPath)) {
            long size = Math.max(0L, chapter.getFileSize());
            return new ChapterDownloadTracker.DownloadStatusDto(
                    chapterId,
                    ChapterDownloadTracker.STATUS_READY,
                    size,
                    size,
                    100,
                    "준비 완료"
            );
        }
        ChapterDownloadTracker.DownloadStatusDto status = downloadTracker.getStatus(chapterId);
        if (ChapterDownloadTracker.STATUS_READY.equals(status.status())) {
            return new ChapterDownloadTracker.DownloadStatusDto(
                    chapterId,
                    ChapterDownloadTracker.STATUS_IDLE,
                    0L,
                    0L,
                    0,
                    ""
            );
        }
        return status;
    }

    private void downloadIntoCache(ChapterEntity chapter, Path cachePath) throws IOException {
        Files.createDirectories(cachePath.getParent());
        Path tempFile = cachePath.resolveSibling("." + cachePath.getFileName() + "." + UUID.randomUUID() + ".tmp");
        boolean moved = false;
        long chapterId = chapter.getId();
        downloadTracker.startDownloading(chapterId, chapter.getFileSize());
        try {
            StorageType storageType = StorageType.valueOf(chapter.getStorageType());
            StorageProvider provider = storageProviderRegistry.getProvider(storageType);
            StorageLocation location = new StorageLocation(
                    storageType,
                    chapter.getLocalPath(),
                    chapter.getGdriveFileId(),
                    chapter.getEncryptedName(),
                    chapter.getKeyId(),
                    null
            );
            provider.downloadTo(location, tempFile, new StorageProvider.ProgressListener() {
                @Override
                public void onProgress(long bytesRead, long totalBytes) {
                    downloadTracker.updateProgress(chapterId, bytesRead, totalBytes);
                }

                @Override
                public void onDecrypting() {
                    downloadTracker.markDecrypting(chapterId);
                }
            });
            if (coverFiles != null) {
                coverFiles.restoreBeside(chapterId, cachePath);
            }
            try {
                Files.move(tempFile, cachePath, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tempFile, cachePath, StandardCopyOption.REPLACE_EXISTING);
            }
            moved = true;
            downloadTracker.markReady(chapterId);
        } catch (IOException | RuntimeException e) {
            downloadTracker.markFailed(chapterId, e.getMessage());
            throw e;
        } finally {
            if (!moved) {
                Files.deleteIfExists(tempFile);
            }
        }
    }

    private void markChapterCached(ChapterEntity chapter) {
        String now = Instant.now().toString();
        chapter.setCached(true);
        chapter.setCachedAt(now);
        chapter.setLastAccessedAt(now);
        chapterRepository.save(chapter);
    }

    @FunctionalInterface
    public interface CheckedPathFunction<T> {
        T apply(Path cachedArchivePath) throws IOException;
    }
}
