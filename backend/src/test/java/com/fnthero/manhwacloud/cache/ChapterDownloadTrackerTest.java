package com.fnthero.manhwacloud.cache;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class ChapterDownloadTrackerTest {

    @Test
    void transitionsIdleToDownloadingDecryptingReadyAndCapsPercentAt100() {
        ChapterDownloadTracker tracker = new ChapterDownloadTracker();
        long chapterId = 42L;

        ChapterDownloadTracker.DownloadStatusDto idle = tracker.getStatus(chapterId);
        assertThat(idle.chapterId()).isEqualTo(chapterId);
        assertThat(idle.status()).isEqualTo(ChapterDownloadTracker.STATUS_IDLE);
        assertThat(idle.percent()).isZero();

        tracker.startDownloading(chapterId, 1000L);
        ChapterDownloadTracker.DownloadStatusDto started = tracker.getStatus(chapterId);
        assertThat(started.status()).isEqualTo(ChapterDownloadTracker.STATUS_DOWNLOADING);
        assertThat(started.downloadedBytes()).isZero();
        assertThat(started.totalBytes()).isEqualTo(1000L);
        assertThat(started.percent()).isZero();
        assertThat(started.bytesPerSecond()).isZero();

        tracker.updateProgress(chapterId, 450L, 1000L);
        ChapterDownloadTracker.DownloadStatusDto mid = tracker.getStatus(chapterId);
        assertThat(mid.status()).isEqualTo(ChapterDownloadTracker.STATUS_DOWNLOADING);
        assertThat(mid.downloadedBytes()).isEqualTo(450L);
        assertThat(mid.totalBytes()).isEqualTo(1000L);
        assertThat(mid.percent()).isEqualTo(45);

        // Exceeding totalBytes must cap percent at 100
        tracker.updateProgress(chapterId, 1500L, 1000L);
        ChapterDownloadTracker.DownloadStatusDto capped = tracker.getStatus(chapterId);
        assertThat(capped.status()).isEqualTo(ChapterDownloadTracker.STATUS_DOWNLOADING);
        assertThat(capped.percent()).isEqualTo(100);

        tracker.markDecrypting(chapterId);
        ChapterDownloadTracker.DownloadStatusDto decrypting = tracker.getStatus(chapterId);
        assertThat(decrypting.status()).isEqualTo(ChapterDownloadTracker.STATUS_DECRYPTING);
        assertThat(decrypting.percent()).isEqualTo(100);

        tracker.markReady(chapterId);
        ChapterDownloadTracker.DownloadStatusDto ready = tracker.getStatus(chapterId);
        assertThat(ready.status()).isEqualTo(ChapterDownloadTracker.STATUS_READY);
        assertThat(ready.downloadedBytes()).isEqualTo(1000L);
        assertThat(ready.totalBytes()).isEqualTo(1000L);
        assertThat(ready.percent()).isEqualTo(100);
    }

    @Test
    void markFailedPreservesProgressAndSetsFailureMessage() {
        ChapterDownloadTracker tracker = new ChapterDownloadTracker();
        long chapterId = 99L;

        tracker.startDownloading(chapterId, 2000L);
        tracker.updateProgress(chapterId, 500L, 2000L);
        tracker.markFailed(chapterId, "네트워크 오류");

        ChapterDownloadTracker.DownloadStatusDto failed = tracker.getStatus(chapterId);
        assertThat(failed.status()).isEqualTo(ChapterDownloadTracker.STATUS_FAILED);
        assertThat(failed.downloadedBytes()).isEqualTo(500L);
        assertThat(failed.totalBytes()).isEqualTo(2000L);
        assertThat(failed.percent()).isEqualTo(25);
        assertThat(failed.message()).isEqualTo("네트워크 오류");
    }
}
