package com.fnthero.manhwacloud.cache;

import com.fnthero.manhwacloud.sse.SseEventPublisher;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Tracks real-time on-demand download and decryption progress per chapter.
 */
@Component
public class ChapterDownloadTracker {

    public static final String STATUS_IDLE = "IDLE";
    public static final String STATUS_DOWNLOADING = "DOWNLOADING";
    public static final String STATUS_DECRYPTING = "DECRYPTING";
    public static final String STATUS_READY = "READY";
    public static final String STATUS_FAILED = "FAILED";

    private static final long MIN_SPEED_ELAPSED_NANOS = 100_000_000L; // 100ms
    private static final long SPEED_SAMPLE_WINDOW_NANOS = 250_000_000L; // 250ms

    private final ConcurrentHashMap<Long, DownloadStatusDto> statusMap = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Long, ProgressTiming> timingMap = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Long, Integer> lastPublishedPercent = new ConcurrentHashMap<>();
    private final SseEventPublisher sseEventPublisher;

    public ChapterDownloadTracker() {
        this(null);
    }

    @Autowired
    public ChapterDownloadTracker(SseEventPublisher sseEventPublisher) {
        this.sseEventPublisher = sseEventPublisher;
    }

    public void startDownloading(long chapterId, long totalBytes) {
        long safeTotal = Math.max(0L, totalBytes);
        long now = System.nanoTime();
        timingMap.put(chapterId, new ProgressTiming(now, now, 0L, 0L));
        lastPublishedPercent.put(chapterId, 0);
        DownloadStatusDto dto = new DownloadStatusDto(
                chapterId,
                STATUS_DOWNLOADING,
                0L,
                safeTotal,
                0,
                0L,
                "다운로드를 시작합니다..."
        );
        statusMap.put(chapterId, dto);
        publishProgress(dto);
    }

    public void updateProgress(long chapterId, long downloadedBytes, long totalBytes) {
        long now = System.nanoTime();
        DownloadStatusDto updated = statusMap.compute(chapterId, (id, existing) -> {
            long safeDownloaded = Math.max(0L, downloadedBytes);
            long effectiveTotal = totalBytes > 0
                    ? totalBytes
                    : (existing != null ? existing.totalBytes() : 0L);
            int percent = calculatePercent(safeDownloaded, effectiveTotal);
            long bytesPerSecond = computeBytesPerSecond(id, safeDownloaded, now);
            return new DownloadStatusDto(
                    id,
                    STATUS_DOWNLOADING,
                    safeDownloaded,
                    effectiveTotal,
                    percent,
                    bytesPerSecond,
                    "다운로드 중..."
            );
        });
        Integer prevPercent = lastPublishedPercent.get(chapterId);
        if (updated != null && (prevPercent == null || prevPercent != updated.percent())) {
            lastPublishedPercent.put(chapterId, updated.percent());
            publishProgress(updated);
        }
    }

    public void markDecrypting(long chapterId) {
        DownloadStatusDto updated = statusMap.compute(chapterId, (id, existing) -> {
            long total = existing != null ? existing.totalBytes() : 0L;
            long downloaded = total > 0 ? total : (existing != null ? existing.downloadedBytes() : 0L);
            int percent = total > 0 ? 100 : (existing != null ? Math.min(100, existing.percent()) : 100);
            long speed = existing != null ? existing.bytesPerSecond() : 0L;
            return new DownloadStatusDto(
                    id,
                    STATUS_DECRYPTING,
                    downloaded,
                    total,
                    percent,
                    speed,
                    "아카이브 복호화 중..."
            );
        });
        publishProgress(updated);
    }

    public void markReady(long chapterId) {
        timingMap.remove(chapterId);
        lastPublishedPercent.remove(chapterId);
        DownloadStatusDto updated = statusMap.compute(chapterId, (id, existing) -> {
            long total = existing != null ? existing.totalBytes() : 0L;
            return new DownloadStatusDto(
                    id,
                    STATUS_READY,
                    total,
                    total,
                    100,
                    0L,
                    "준비 완료"
            );
        });
        publishProgress(updated);
    }

    public void markFailed(long chapterId, String message) {
        timingMap.remove(chapterId);
        lastPublishedPercent.remove(chapterId);
        String safeMessage = (message != null && !message.isBlank()) ? message : "다운로드 실패";
        DownloadStatusDto updated = statusMap.compute(chapterId, (id, existing) -> {
            long downloaded = existing != null ? existing.downloadedBytes() : 0L;
            long total = existing != null ? existing.totalBytes() : 0L;
            int percent = existing != null ? existing.percent() : 0;
            return new DownloadStatusDto(
                    id,
                    STATUS_FAILED,
                    downloaded,
                    total,
                    percent,
                    0L,
                    safeMessage
            );
        });
        publishProgress(updated);
    }

    private void publishProgress(DownloadStatusDto dto) {
        if (sseEventPublisher == null || dto == null) {
            return;
        }
        try {
            sseEventPublisher.publishToAll("chapter.download.progress", dto);
        } catch (RuntimeException ignored) {
            // Best-effort SSE notification
        }
    }

    public DownloadStatusDto getStatus(long chapterId) {
        return statusMap.getOrDefault(
                chapterId,
                new DownloadStatusDto(chapterId, STATUS_IDLE, 0L, 0L, 0, 0L, "")
        );
    }

    private long computeBytesPerSecond(long chapterId, long downloadedBytes, long nowNanos) {
        ProgressTiming timing = timingMap.computeIfAbsent(
                chapterId,
                id -> new ProgressTiming(nowNanos, nowNanos, 0L, 0L)
        );
        synchronized (timing) {
            long totalElapsed = nowNanos - timing.startNanos;
            if (totalElapsed < MIN_SPEED_ELAPSED_NANOS || downloadedBytes <= 0L) {
                return timing.smoothedBps;
            }
            long windowElapsed = nowNanos - timing.lastSampleNanos;
            if (timing.smoothedBps == 0L) {
                long avgBps = (downloadedBytes * 1_000_000_000L) / totalElapsed;
                timing.smoothedBps = avgBps;
                timing.lastSampleNanos = nowNanos;
                timing.lastSampleBytes = downloadedBytes;
            } else if (windowElapsed >= SPEED_SAMPLE_WINDOW_NANOS && downloadedBytes >= timing.lastSampleBytes) {
                long deltaBytes = downloadedBytes - timing.lastSampleBytes;
                long instantBps = (deltaBytes * 1_000_000_000L) / windowElapsed;
                timing.smoothedBps = Math.round(instantBps * 0.6 + timing.smoothedBps * 0.4);
                timing.lastSampleNanos = nowNanos;
                timing.lastSampleBytes = downloadedBytes;
            }
            return timing.smoothedBps;
        }
    }

    private static final class ProgressTiming {
        final long startNanos;
        long lastSampleNanos;
        long lastSampleBytes;
        long smoothedBps;

        ProgressTiming(long startNanos, long lastSampleNanos, long lastSampleBytes, long smoothedBps) {
            this.startNanos = startNanos;
            this.lastSampleNanos = lastSampleNanos;
            this.lastSampleBytes = lastSampleBytes;
            this.smoothedBps = smoothedBps;
        }
    }

    private static int calculatePercent(long downloadedBytes, long totalBytes) {
        if (totalBytes <= 0L) {
            return 0;
        }
        long raw = (downloadedBytes * 100L) / totalBytes;
        return (int) Math.max(0L, Math.min(100L, raw));
    }

    public record DownloadStatusDto(
            long chapterId,
            String status,
            long downloadedBytes,
            long totalBytes,
            int percent,
            long bytesPerSecond,
            String message
    ) {
        public DownloadStatusDto(
                long chapterId,
                String status,
                long downloadedBytes,
                long totalBytes,
                int percent,
                String message
        ) {
            this(chapterId, status, downloadedBytes, totalBytes, percent, 0L, message);
        }
    }
}
