package com.fnthero.manhwacloud.cache;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fnthero.manhwacloud.config.AppProperties;
import com.fnthero.manhwacloud.domain.ChapterEntity;
import com.fnthero.manhwacloud.domain.ChapterRepository;
import com.fnthero.manhwacloud.domain.ReadingProgressEntity;
import com.fnthero.manhwacloud.domain.ReadingProgressId;
import com.fnthero.manhwacloud.domain.ReadingProgressRepository;
import com.fnthero.manhwacloud.storage.StorageProviderRegistry;
import com.fnthero.manhwacloud.storage.StorageType;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.locks.Lock;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.ObjectProvider;

class CacheEvictionSchedulerTest {

    @TempDir
    Path tempDir;

    private Map<Long, ChapterEntity> chapterStore;
    private Map<Long, List<ReadingProgressEntity>> progressStore;
    private ChapterCacheResolver cacheResolver;
    private CacheEvictionScheduler evictionScheduler;
    private PageThumbnailService thumbnails;

    @BeforeEach
    void setUp() throws Exception {
        chapterStore = new LinkedHashMap<>();
        progressStore = new LinkedHashMap<>();

        ChapterRepository chapterRepository = mock(ChapterRepository.class);
        when(chapterRepository.findById(any())).thenAnswer(inv -> Optional.ofNullable(chapterStore.get(inv.getArgument(0))));
        when(chapterRepository.save(any(ChapterEntity.class))).thenAnswer(inv -> {
            ChapterEntity ch = inv.getArgument(0);
            chapterStore.put(ch.getId(), ch);
            return ch;
        });
        when(chapterRepository.findByCachedTrueOrderByLastAccessedAtAsc()).thenAnswer(inv ->
                chapterStore.values().stream()
                        .filter(ChapterEntity::isCached)
                        .sorted(Comparator.comparing(c -> c.getLastAccessedAt() != null ? c.getLastAccessedAt() : ""))
                        .toList()
        );
        when(chapterRepository.findByCachedTrueAndPinnedFalseOrderByLastAccessedAtAsc()).thenAnswer(inv ->
                chapterStore.values().stream()
                        .filter(c -> c.isCached() && !c.isPinned())
                        .sorted(Comparator.comparing(c -> c.getLastAccessedAt() != null ? c.getLastAccessedAt() : ""))
                        .toList()
        );

        ReadingProgressRepository progressRepository = mock(ReadingProgressRepository.class);
        when(progressRepository.findByIdChapterId(any())).thenAnswer(inv ->
                progressStore.getOrDefault(inv.getArgument(0), List.of())
        );

        AppProperties props = new AppProperties(
                tempDir.toAbsolutePath().toString(),
                new AppProperties.CacheProperties(1, 7, 0),
                new AppProperties.SecurityProperties("test-secret"),
                new AppProperties.CryptoProperties("test-key"),
                new AppProperties.GoogleProperties("", "", "http://localhost:8080/api/admin/gdrive/callback")
        );
        Files.createDirectories(props.cacheDir());

        @SuppressWarnings("unchecked")
        ObjectProvider<CacheEvictionScheduler> provider = mock(ObjectProvider.class);
        StorageProviderRegistry registry = new StorageProviderRegistry(List.of());
        cacheResolver = new ChapterCacheResolver(chapterRepository, registry, props, provider);
        thumbnails = mock(PageThumbnailService.class);
        evictionScheduler = new CacheEvictionScheduler(cacheResolver, chapterRepository, progressRepository, props, thumbnails);
    }

    @Test
    void evictsCompletedOver24hAndUnusedOverTtlWhileKeepingActiveAndRecent() throws Exception {
        Instant now = Instant.parse("2026-12-03T12:00:00Z");

        // 1) Completed & accessed 25h ago -> MUST be evicted
        Path f1 = createCachedChapter(1L, now.minus(Duration.ofHours(25)), 100);
        addProgress(1L, 1L, true, now.minus(Duration.ofHours(25)));

        // 2) Completed & accessed 12h ago -> MUST stay
        Path f2 = createCachedChapter(2L, now.minus(Duration.ofHours(12)), 100);
        addProgress(2L, 1L, true, now.minus(Duration.ofHours(12)));

        // 3) Not completed & accessed 25h ago -> MUST stay
        Path f3 = createCachedChapter(3L, now.minus(Duration.ofHours(25)), 100);
        addProgress(3L, 1L, false, now.minus(Duration.ofHours(25)));

        // 4) Not completed & accessed 8 days ago (> 7d TTL) -> MUST be evicted
        Path f4 = createCachedChapter(4L, now.minus(Duration.ofDays(8)), 100);

        // 5) Expired by TTL, but currently holding readLock -> MUST be skipped safely
        Path f5 = createCachedChapter(5L, now.minus(Duration.ofDays(10)), 100);
        Lock activeReadLock = cacheResolver.getChapterLock(5L).readLock();
        activeReadLock.lock();
        try {
            int evicted = evictionScheduler.runEvictionPass(now, 10_000_000L);
            assertThat(evicted).isEqualTo(2);
        } finally {
            activeReadLock.unlock();
        }

        assertThat(Files.exists(f1)).isFalse();
        assertThat(chapterStore.get(1L).isCached()).isFalse();

        assertThat(Files.exists(f2)).isTrue();
        assertThat(Files.exists(f3)).isTrue();

        assertThat(Files.exists(f4)).isFalse();
        assertThat(chapterStore.get(4L).isCached()).isFalse();

        assertThat(Files.exists(f5)).isTrue();
        assertThat(chapterStore.get(5L).isCached()).isTrue();
    }

    @Test
    void evictsLeastRecentlyUsedWhenExceedingHighWatermarkUntilLowWatermark() throws Exception {
        Instant now = Instant.parse("2026-12-03T12:00:00Z");

        // maxCacheBytes = 1000 -> High Watermark = 900, Low Watermark = 750
        // 4 files x 250 bytes = 1000 bytes (> 900). Evicting oldest 1 file drops to 750 (<= 750).
        Path oldest = createCachedChapter(10L, now.minus(Duration.ofHours(4)), 250);
        Path second = createCachedChapter(11L, now.minus(Duration.ofHours(3)), 250);
        Path third = createCachedChapter(12L, now.minus(Duration.ofHours(2)), 250);
        Path newest = createCachedChapter(13L, now.minus(Duration.ofHours(1)), 250);

        int evicted = evictionScheduler.runEvictionPass(now, 1000L);

        assertThat(evicted).isEqualTo(1);
        assertThat(Files.exists(oldest)).isFalse();
        assertThat(chapterStore.get(10L).isCached()).isFalse();

        assertThat(Files.exists(second)).isTrue();
        assertThat(Files.exists(third)).isTrue();
        assertThat(Files.exists(newest)).isTrue();
    }

    @Test
    void neverEvictsPinnedChaptersEvenWhenOverTtlOrCapacity() throws Exception {
        Instant now = Instant.parse("2026-12-03T12:00:00Z");
        Path pinnedFile = createCachedChapter(99L, now.minus(Duration.ofDays(30)), 950);
        ChapterEntity pinnedChapter = chapterStore.get(99L);
        pinnedChapter.setPinned(true);
        chapterStore.put(99L, pinnedChapter);

        int evicted = evictionScheduler.runEvictionPass(now, 1000L);
        assertThat(evicted).isZero();
        assertThat(Files.exists(pinnedFile)).isTrue();
        assertThat(chapterStore.get(99L).isCached()).isTrue();
        assertThat(chapterStore.get(99L).isPinned()).isTrue();
    }

    @Test
    void keepsCacheWhenThumbnailUploadFailsAndNeverDeletesLocalOriginal() throws Exception {
        Instant old = Instant.parse("2026-12-01T12:00:00Z");
        Path driveCache = createCachedChapter(1L, old, 100);
        Path localOriginal = createCachedChapter(2L, old, 100);
        chapterStore.get(2L).setStorageType(StorageType.LOCAL.name());
        doThrow(new IOException("Drive unavailable")).when(thumbnails).archiveBeforeEviction(chapterStore.get(1L));

        assertThat(evictionScheduler.evictAllUnused()).isZero();
        assertThat(driveCache).exists();
        assertThat(localOriginal).exists();
        assertThat(chapterStore.get(1L).isCached()).isTrue();
    }

    private Path createCachedChapter(long chapterId, Instant lastAccessed, int sizeBytes) throws Exception {
        ChapterEntity ch = new ChapterEntity();
        ch.setId(chapterId);
        ch.setFileFormat("CBZ");
        ch.setStorageType(StorageType.GDRIVE_ENC.name());
        ch.setCached(true);
        ch.setCachedAt(lastAccessed.toString());
        ch.setLastAccessedAt(lastAccessed.toString());
        chapterStore.put(chapterId, ch);

        Path cachePath = cacheResolver.resolveCachePath(chapterId, "CBZ");
        Files.createDirectories(cachePath.getParent());
        Files.write(cachePath, new byte[sizeBytes]);
        return cachePath;
    }

    private void addProgress(long chapterId, long userId, boolean completed, Instant lastReadAt) {
        ReadingProgressEntity p = new ReadingProgressEntity();
        p.setId(new ReadingProgressId(userId, chapterId));
        p.setCompleted(completed);
        p.setLastReadAt(lastReadAt.toString());
        progressStore.computeIfAbsent(chapterId, k -> new ArrayList<>()).add(p);
    }
}
