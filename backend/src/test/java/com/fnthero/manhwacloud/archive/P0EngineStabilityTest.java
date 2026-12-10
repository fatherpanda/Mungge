package com.fnthero.manhwacloud.archive;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fnthero.manhwacloud.cache.CacheEvictionScheduler;
import com.fnthero.manhwacloud.cache.ChapterCacheResolver;
import com.fnthero.manhwacloud.config.AppProperties;
import com.fnthero.manhwacloud.domain.ChapterRepository;
import com.fnthero.manhwacloud.storage.StorageProviderRegistry;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.ObjectProvider;

class P0EngineStabilityTest {

    @TempDir
    Path tempDir;

    @Test
    void blocksSinglePageExceedingMaxSinglePageBytes() throws Exception {
        Path oversizedCbz = tempDir.resolve("oversized-page.cbz");
        long oversizedBytes = ArchiveLimits.MAX_SINGLE_PAGE_BYTES + 1024L;
        byte[] zeroChunk = new byte[64 * 1024];

        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(oversizedCbz))) {
            zos.putNextEntry(new ZipEntry("001.png"));
            long remaining = oversizedBytes;
            while (remaining > 0) {
                int toWrite = (int) Math.min(zeroChunk.length, remaining);
                zos.write(zeroChunk, 0, toWrite);
                remaining -= toWrite;
            }
            zos.closeEntry();
        }

        ZipArchiveReader zipReader = new ZipArchiveReader();
        assertThatThrownBy(() -> zipReader.extractEntry(oversizedCbz, "001.png", OutputStream.nullOutputStream()))
                .isInstanceOf(IOException.class)
                .hasMessageContaining(String.valueOf(ArchiveLimits.MAX_SINGLE_PAGE_BYTES));
    }

    @Test
    void blocksPixelBombBeforeDecodingWithImageIo() throws Exception {
        Path pixelBombPng = tempDir.resolve("pixel-bomb.png");
        Files.write(pixelBombPng, createMinimalPngHeader(10_000, 10_000));

        ThumbnailGenerator fallbackGenerator = new ThumbnailGenerator("non-existent-cwebp-binary");
        assertThat(fallbackGenerator.isCwebpAvailable()).isFalse();

        Path targetThumb = tempDir.resolve("thumbs/pixel-bomb.jpg");
        assertThatThrownBy(() -> fallbackGenerator.generateThumbnail(pixelBombPng, targetThumb))
                .isInstanceOf(IOException.class)
                .hasMessageContaining("maximum allowed pixel count");
        assertThat(Files.exists(targetThumb)).isFalse();
    }

    @Test
    void releasesInFlightPrefetchWhenQueueSaturated() throws Exception {
        ChapterRepository chapterRepository = mock(ChapterRepository.class);
        CountDownLatch workersStarted = new CountDownLatch(2);
        CountDownLatch releaseWorkers = new CountDownLatch(1);
        CountDownLatch initialBatchDequeued = new CountDownLatch(12);
        CountDownLatch retryExecuted = new CountDownLatch(1);

        long rejectedChapterId = 999L;

        when(chapterRepository.findById(anyLong())).thenAnswer(invocation -> {
            long chapterId = invocation.getArgument(0);
            if (chapterId == rejectedChapterId) {
                retryExecuted.countDown();
                return Optional.empty();
            }
            workersStarted.countDown();
            releaseWorkers.await(10, TimeUnit.SECONDS);
            initialBatchDequeued.countDown();
            return Optional.empty();
        });

        StorageProviderRegistry registry = new StorageProviderRegistry(List.of());
        AppProperties props = new AppProperties(
                tempDir.toAbsolutePath().toString(),
                new AppProperties.CacheProperties(2, 7, 0),
                new AppProperties.SecurityProperties("test-secret"),
                new AppProperties.CryptoProperties("test-key"),
                new AppProperties.GoogleProperties("", "", "http://localhost:8080/api/admin/gdrive/callback")
        );

        @SuppressWarnings("unchecked")
        ObjectProvider<CacheEvictionScheduler> evictionProvider = mock(ObjectProvider.class);
        when(evictionProvider.getIfAvailable()).thenReturn(null);

        ChapterCacheResolver resolver = new ChapterCacheResolver(chapterRepository, registry, props, evictionProvider);
        try {
            // 2 active workers + 10 bounded queue slots = 12 tasks to saturate prefetchExecutor
            for (long id = 1L; id <= 12L; id++) {
                resolver.prefetchChapterAsync(id);
            }
            assertThat(workersStarted.await(5, TimeUnit.SECONDS)).isTrue();

            // 13th task must be rejected by AbortPolicy and removed from inFlightPrefetches
            resolver.prefetchChapterAsync(rejectedChapterId);

            // Unblock initial batch and wait until all 12 tasks have been dequeued from the queue
            releaseWorkers.countDown();
            assertThat(initialBatchDequeued.await(5, TimeUnit.SECONDS)).isTrue();

            // Re-submitting the previously rejected chapter must succeed (not permanently locked)
            resolver.prefetchChapterAsync(rejectedChapterId);
            assertThat(retryExecuted.await(5, TimeUnit.SECONDS)).isTrue();
        } finally {
            releaseWorkers.countDown();
            resolver.shutdown();
        }
    }

    private static byte[] createMinimalPngHeader(int width, int height) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        // PNG signature
        baos.write(new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A});

        // IHDR chunk data (13 bytes)
        ByteArrayOutputStream ihdrData = new ByteArrayOutputStream();
        try (DataOutputStream dos = new DataOutputStream(ihdrData)) {
            dos.writeInt(width);
            dos.writeInt(height);
            dos.writeByte(8); // bit depth
            dos.writeByte(2); // color type: truecolor RGB
            dos.writeByte(0); // compression method
            dos.writeByte(0); // filter method
            dos.writeByte(0); // interlace method
        }
        writePngChunk(baos, "IHDR", ihdrData.toByteArray());
        writePngChunk(baos, "IEND", new byte[0]);
        return baos.toByteArray();
    }

    private static void writePngChunk(ByteArrayOutputStream out, String type, byte[] data) throws IOException {
        byte[] typeBytes = type.getBytes(StandardCharsets.US_ASCII);
        CRC32 crc = new CRC32();
        crc.update(typeBytes);
        crc.update(data);

        DataOutputStream dos = new DataOutputStream(out);
        dos.writeInt(data.length);
        dos.write(typeBytes);
        dos.write(data);
        dos.writeInt((int) crc.getValue());
    }
}
