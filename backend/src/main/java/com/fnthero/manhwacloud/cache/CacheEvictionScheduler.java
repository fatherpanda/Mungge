package com.fnthero.manhwacloud.cache;

import com.fnthero.manhwacloud.config.AppProperties;
import com.fnthero.manhwacloud.domain.ChapterEntity;
import com.fnthero.manhwacloud.domain.ChapterRepository;
import com.fnthero.manhwacloud.domain.ReadingProgressEntity;
import com.fnthero.manhwacloud.domain.ReadingProgressRepository;
import com.fnthero.manhwacloud.storage.StorageType;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/**
 * Scheduled & on-demand cache eviction engine:
 * 1) Completed-chapter expiry (last_accessed_at < NOW - 24h && latest reading progress is completed)
 * 2) Unused TTL expiry (last_accessed_at < NOW - ttlDays)
 * 3) Capacity-based LRU eviction (High Watermark 90% -> Low Watermark 75%)
 * All deletions use `writeLock().tryLock()` to skip actively read chapters without blocking.
 */
@Service
@Slf4j
public class CacheEvictionScheduler {

    public static final int HIGH_WATERMARK_PERCENT = 90;
    public static final int LOW_WATERMARK_PERCENT = 75;
    public static final int COMPLETED_RETENTION_HOURS = 24;
    private static final long BYTES_PER_GB = 1024L * 1024L * 1024L;

    private final ChapterCacheResolver cacheResolver;
    private final ChapterRepository chapterRepository;
    private final ReadingProgressRepository readingProgressRepository;
    private final AppProperties appProperties;
    private final PageThumbnailService thumbnails;
    private final ReentrantLock evictionLock = new ReentrantLock();

    public CacheEvictionScheduler(
            ChapterCacheResolver cacheResolver,
            ChapterRepository chapterRepository,
            ReadingProgressRepository readingProgressRepository,
            AppProperties appProperties,
            PageThumbnailService thumbnails
    ) {
        this.cacheResolver = cacheResolver;
        this.chapterRepository = chapterRepository;
        this.readingProgressRepository = readingProgressRepository;
        this.appProperties = appProperties;
        this.thumbnails = thumbnails;
    }

    @Scheduled(fixedDelay = 3_600_000L) // Hourly
    public void scheduledEviction() {
        runEvictionPass(Instant.now(), getMaxCacheBytes());
    }

    public int runEvictionPass(Instant now, long maxCacheBytes) {
        if (!evictionLock.tryLock()) {
            log.debug("Cache eviction pass already in progress; skipping concurrent run");
            return 0;
        }
        try {
            cacheResolver.flushLastAccessedBatch();
            int evicted = 0;

            Instant completedCutoff = now.minus(Duration.ofHours(COMPLETED_RETENTION_HOURS));
            Instant ttlCutoff = now.minus(Duration.ofDays(appProperties.cache().ttlDays()));
            thumbnails.evictRestoredBundles(ttlCutoff);

            List<ChapterEntity> cachedChapters = chapterRepository.findByCachedTrueAndPinnedFalseOrderByLastAccessedAtAsc();
            for (ChapterEntity chapter : cachedChapters) {
                Instant lastAccessed = parseInstantOrEpoch(chapter.getLastAccessedAt(), chapter.getCachedAt());
                boolean expiredByTtl = lastAccessed.isBefore(ttlCutoff);
                boolean expiredByCompleted = lastAccessed.isBefore(completedCutoff) && isLatestProgressCompleted(chapter.getId());

                if (expiredByTtl || expiredByCompleted) {
                    if (tryEvictChapter(chapter)) {
                        evicted++;
                    }
                }
            }

            evicted += evictByLruToTarget(maxCacheBytes);
            return evicted;
        } finally {
            evictionLock.unlock();
        }
    }

    public int evictByLruToTarget() {
        return evictByLruToTarget(getMaxCacheBytes());
    }

    public int evictByLruToTarget(long maxCacheBytes) {
        long highWatermark = (maxCacheBytes * HIGH_WATERMARK_PERCENT) / 100L;
        long lowWatermark = (maxCacheBytes * LOW_WATERMARK_PERCENT) / 100L;
        long currentUsed = calculateCacheDirectoryBytes();
        if (currentUsed <= highWatermark) {
            return 0;
        }

        int evicted = 0;
        List<ChapterEntity> lruOrder = chapterRepository.findByCachedTrueAndPinnedFalseOrderByLastAccessedAtAsc();
        for (ChapterEntity chapter : lruOrder) {
            if (currentUsed <= lowWatermark) {
                break;
            }
            Path path = cacheResolver.resolveChapterFilePath(chapter);
            long size = fileSizeQuietly(path);
            if (tryEvictChapter(chapter)) {
                evicted++;
                currentUsed = Math.max(0L, currentUsed - size);
            }
        }
        return evicted;
    }

    public int evictAllUnused() {
        if (!evictionLock.tryLock()) {
            log.debug("Cache eviction already in progress; skipping concurrent evictAllUnused");
            return 0;
        }
        try {
            cacheResolver.flushLastAccessedBatch();
            int evicted = 0;
            List<ChapterEntity> cached = chapterRepository.findByCachedTrueAndPinnedFalseOrderByLastAccessedAtAsc();
            for (ChapterEntity chapter : cached) {
                if (tryEvictChapter(chapter)) {
                    evicted++;
                }
            }
            return evicted;
        } finally {
            evictionLock.unlock();
        }
    }

    public CacheStatus getCacheStatus() {
        long usedBytes = calculateCacheDirectoryBytes();
        long maxBytes = getMaxCacheBytes();
        int count = chapterRepository.findByCachedTrueAndPinnedFalseOrderByLastAccessedAtAsc().size();
        return new CacheStatus(
                usedBytes,
                maxBytes,
                count,
                HIGH_WATERMARK_PERCENT,
                LOW_WATERMARK_PERCENT,
                appProperties.cache().ttlDays(),
                COMPLETED_RETENTION_HOURS
        );
    }

    private boolean tryEvictChapter(ChapterEntity chapter) {
        Lock writeLock = cacheResolver.getChapterLock(chapter.getId()).writeLock();
        if (!writeLock.tryLock()) {
            return false; // Currently being read or downloaded; skip safely
        }
        try {
            ChapterEntity current = chapterRepository.findById(chapter.getId()).orElse(null);
            if (current == null || !current.isCached() || current.isPinned()
                    || !StorageType.GDRIVE_ENC.name().equals(current.getStorageType())) {
                return false;
            }
            Path targetPath = cacheResolver.resolveChapterFilePath(current);
            thumbnails.archiveBeforeEviction(current);
            cacheResolver.removeCachedCoverFiles(targetPath);
            Files.deleteIfExists(targetPath);
            current.setCached(false);
            current.setCachedAt(null);
            current.setLocalPath(null);
            chapterRepository.save(current);
            return true;
        } catch (IOException | RuntimeException e) {
            log.warn("Cannot evict cache for chapter {}", chapter.getId(), e);
            return false;
        } finally {
            writeLock.unlock();
        }
    }

    private boolean isLatestProgressCompleted(long chapterId) {
        List<ReadingProgressEntity> records = readingProgressRepository.findByIdChapterId(chapterId);
        if (records.isEmpty()) {
            return false;
        }
        return records.stream()
                .max(Comparator.comparing(r -> r.getLastReadAt() != null ? r.getLastReadAt() : ""))
                .map(ReadingProgressEntity::isCompleted)
                .orElse(false);
    }

    private long getMaxCacheBytes() {
        return (long) appProperties.cache().maxGb() * BYTES_PER_GB;
    }

    private long calculateCacheDirectoryBytes() {
        return chapterRepository.findByCachedTrueAndPinnedFalseOrderByLastAccessedAtAsc().stream()
                .map(cacheResolver::resolveChapterFilePath)
                .mapToLong(CacheEvictionScheduler::fileSizeQuietly)
                .sum();
    }

    private static long fileSizeQuietly(Path path) {
        try {
            return Files.isRegularFile(path) ? Files.size(path) : 0L;
        } catch (IOException e) {
            return 0L;
        }
    }

    private static Instant parseInstantOrEpoch(String primary, String fallback) {
        String candidate = (primary != null && !primary.isBlank()) ? primary : fallback;
        if (candidate == null || candidate.isBlank()) {
            return Instant.EPOCH;
        }
        try {
            return Instant.parse(candidate);
        } catch (Exception e) {
            return Instant.EPOCH;
        }
    }

    public record CacheStatus(
            long usedBytes,
            long maxBytes,
            int cachedChapterCount,
            int highWatermarkPercent,
            int lowWatermarkPercent,
            int ttlDays,
            int completedRetentionHours
    ) {
    }
}
