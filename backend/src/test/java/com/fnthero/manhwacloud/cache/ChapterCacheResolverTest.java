package com.fnthero.manhwacloud.cache;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fnthero.manhwacloud.config.AppProperties;
import com.fnthero.manhwacloud.domain.ChapterEntity;
import com.fnthero.manhwacloud.domain.ChapterRepository;
import com.fnthero.manhwacloud.storage.StorageLocation;
import com.fnthero.manhwacloud.storage.StorageProvider;
import com.fnthero.manhwacloud.storage.StorageProviderRegistry;
import com.fnthero.manhwacloud.storage.StorageType;
import com.fnthero.manhwacloud.storage.UploadMetadata;
import com.fnthero.manhwacloud.storage.UploadResult;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.ObjectProvider;

class ChapterCacheResolverTest {

    @TempDir
    Path tempDir;

    @ParameterizedTest
    @ValueSource(strings = {"nested/book.cbz", "../book.cbz", ".", ".."})
    void generatedPathsRequireAnArchiveBasename(String filename) {
        AppProperties props = new AppProperties(tempDir.toString(), null, null, null, null);
        ChapterCacheResolver resolver = new ChapterCacheResolver(null, null, props, null);
        ChapterEntity chapter = new ChapterEntity();
        chapter.setId(101L);
        chapter.setLibraryId(1L);
        chapter.setOriginalFilename(filename);
        chapter.setStorageType("LOCAL");

        assertThatThrownBy(() -> resolver.resolveChapterFilePath(chapter))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> resolver.resolveCloudCachePath(chapter))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void concurrentRequestsForSameChapterTriggerDownloadExactlyOnce() throws Exception {
        ChapterRepository chapterRepository = mock(ChapterRepository.class);
        ChapterEntity chapter = new ChapterEntity();
        chapter.setId(101L);
        chapter.setLibraryId(1L);
        chapter.setSeriesId(10L);
        chapter.setVolumeId(100L);
        chapter.setFileFormat("CBZ");
        chapter.setStorageType("LOCAL");
        chapter.setLocalPath("lib-1/sample.cbz");
        chapter.setOriginalFilename("sample.cbz");
        chapter.setOriginalChecksum("abc123");
        chapter.setTitle("Ch 1");

        when(chapterRepository.findById(101L)).thenReturn(Optional.of(chapter));
        when(chapterRepository.save(any(ChapterEntity.class))).thenAnswer(inv -> inv.getArgument(0));

        AtomicInteger downloadCount = new AtomicInteger(0);
        byte[] payload = "PK-fake-cbz-archive-content".getBytes(StandardCharsets.UTF_8);

        StorageProvider stubProvider = new StorageProvider() {
            @Override
            public UploadResult upload(Path localFile, UploadMetadata metadata) {
                throw new UnsupportedOperationException();
            }

            @Override
            public void downloadTo(StorageLocation location, Path destination) throws IOException {
                downloadCount.incrementAndGet();
                try {
                    Thread.sleep(60); // Amplify contention across 10 threads
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                Files.write(destination, payload);
            }

            @Override
            public void delete(StorageLocation location) {
                throw new UnsupportedOperationException();
            }

            @Override
            public StorageType supportedType() {
                return StorageType.LOCAL;
            }
        };

        StorageProviderRegistry registry = new StorageProviderRegistry(List.of(stubProvider));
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

        int threads = 10;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch startGate = new CountDownLatch(1);
        List<Future<byte[]>> futures = new ArrayList<>();

        try {
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    startGate.await();
                    return resolver.withCachedChapter(101L, Files::readAllBytes);
                }));
            }
            startGate.countDown();

            for (Future<byte[]> future : futures) {
                assertThat(future.get(10, TimeUnit.SECONDS)).isEqualTo(payload);
            }
        } finally {
            pool.shutdownNow();
            resolver.shutdown();
        }

        assertThat(downloadCount.get()).isEqualTo(1);
        assertThat(Files.isRegularFile(resolver.resolveCachePath(101L, "CBZ"))).isTrue();
    }

    @Test
    void selfHealsWhenDiskCacheFileDeletedDespiteDbCachedTrue() throws Exception {
        ChapterRepository chapterRepository = mock(ChapterRepository.class);
        ChapterEntity chapter = new ChapterEntity();
        chapter.setId(202L);
        chapter.setFileFormat("CBZ");
        chapter.setStorageType("LOCAL");
        chapter.setCached(true); // DB thinks it is cached, but disk file does not exist

        when(chapterRepository.findById(202L)).thenReturn(Optional.of(chapter));
        when(chapterRepository.save(any(ChapterEntity.class))).thenAnswer(inv -> inv.getArgument(0));

        AtomicInteger downloadCount = new AtomicInteger(0);
        StorageProvider stubProvider = new StorageProvider() {
            @Override
            public UploadResult upload(Path localFile, UploadMetadata metadata) {
                throw new UnsupportedOperationException();
            }

            @Override
            public void downloadTo(StorageLocation location, Path destination) throws IOException {
                downloadCount.incrementAndGet();
                Files.writeString(destination, "healed-content");
            }

            @Override
            public void delete(StorageLocation location) {
                throw new UnsupportedOperationException();
            }

            @Override
            public StorageType supportedType() {
                return StorageType.LOCAL;
            }
        };

        StorageProviderRegistry registry = new StorageProviderRegistry(List.of(stubProvider));
        AppProperties props = new AppProperties(
                tempDir.toAbsolutePath().toString(),
                new AppProperties.CacheProperties(2, 7, 0),
                new AppProperties.SecurityProperties("test-secret"),
                new AppProperties.CryptoProperties("test-key"),
                new AppProperties.GoogleProperties("", "", "http://localhost:8080/api/admin/gdrive/callback")
        );
        @SuppressWarnings("unchecked")
        ObjectProvider<CacheEvictionScheduler> evictionProvider = mock(ObjectProvider.class);
        ChapterCacheResolver resolver = new ChapterCacheResolver(chapterRepository, registry, props, evictionProvider);

        try {
            String content = resolver.withCachedChapter(202L, Files::readString);
            assertThat(content).isEqualTo("healed-content");
            assertThat(downloadCount.get()).isEqualTo(1);
        } finally {
            resolver.shutdown();
        }
    }

    @Test
    void gdriveChapterCachesInsideDedicatedCacheDirIsolatedFromWatchFolders() throws Exception {
        ChapterRepository chapterRepository = mock(ChapterRepository.class);
        ChapterEntity chapter = new ChapterEntity();
        chapter.setId(303L);
        chapter.setLibraryId(2L);
        chapter.setSeriesId(20L);
        chapter.setVolumeId(200L);
        chapter.setFileFormat("ZIP");
        chapter.setStorageType("GDRIVE_ENC");
        chapter.setGdriveFileId("gdrive-303");
        chapter.setEncryptedName("303.enc");
        chapter.setOriginalFilename("1화.zip");
        chapter.setOriginalChecksum("chk-303");
        chapter.setTitle("1화");

        when(chapterRepository.findById(303L)).thenReturn(Optional.of(chapter));
        when(chapterRepository.save(any(ChapterEntity.class))).thenAnswer(inv -> inv.getArgument(0));

        StorageProvider stubProvider = new StorageProvider() {
            @Override
            public UploadResult upload(Path localFile, UploadMetadata metadata) {
                throw new UnsupportedOperationException();
            }

            @Override
            public void downloadTo(StorageLocation location, Path destination) throws IOException {
                Files.writeString(destination, "cloud-archive");
            }

            @Override
            public void delete(StorageLocation location) {
                throw new UnsupportedOperationException();
            }

            @Override
            public StorageType supportedType() {
                return StorageType.GDRIVE_ENC;
            }
        };

        StorageProviderRegistry registry = new StorageProviderRegistry(List.of(stubProvider));
        AppProperties props = new AppProperties(
                tempDir.toAbsolutePath().toString(),
                new AppProperties.CacheProperties(2, 7, 0),
                new AppProperties.SecurityProperties("test-secret"),
                new AppProperties.CryptoProperties("test-key"),
                new AppProperties.GoogleProperties("", "", "http://localhost:8080/api/admin/gdrive/callback")
        );
        @SuppressWarnings("unchecked")
        ObjectProvider<CacheEvictionScheduler> evictionProvider = mock(ObjectProvider.class);
        ChapterCacheResolver resolver = new ChapterCacheResolver(chapterRepository, registry, props, evictionProvider);

        try {
            Path resolved = resolver.withCachedChapter(303L, path -> path);
            assertThat(resolved).startsWith(props.cacheDir().toAbsolutePath().normalize());
            assertThat(chapter.getLocalPath()).isEqualTo(resolved.toString());
            assertThat(Files.readString(resolved)).isEqualTo("cloud-archive");
        } finally {
            resolver.shutdown();
        }
    }
}
