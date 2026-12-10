package com.fnthero.manhwacloud.ingest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.fnthero.manhwacloud.cache.ChapterCacheResolver;
import com.fnthero.manhwacloud.config.AppProperties;
import com.fnthero.manhwacloud.config.DataDirectoryInitializer;
import com.fnthero.manhwacloud.domain.ChapterCoverFileRepository;
import com.fnthero.manhwacloud.domain.ChapterEntity;
import com.fnthero.manhwacloud.domain.ChapterRepository;
import com.fnthero.manhwacloud.domain.IngestJobEntity;
import com.fnthero.manhwacloud.domain.IngestJobRepository;
import com.fnthero.manhwacloud.domain.LibraryEntity;
import com.fnthero.manhwacloud.domain.LibraryRepository;
import com.fnthero.manhwacloud.gdrive.GDriveEncryptedStorageProvider;
import com.fnthero.manhwacloud.storage.StorageLocation;
import com.fnthero.manhwacloud.storage.StorageProvider;
import com.fnthero.manhwacloud.storage.StorageType;
import com.fnthero.manhwacloud.storage.UploadMetadata;
import com.fnthero.manhwacloud.storage.UploadResult;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@SpringBootTest
@ActiveProfiles("test")
class LibraryCloudSyncServiceTest {

    @TestConfiguration
    static class MockGDriveConfig {
        @Bean
        @Primary
        GDriveEncryptedStorageProvider mockGdriveStorageProvider() {
            GDriveEncryptedStorageProvider mock = Mockito.mock(GDriveEncryptedStorageProvider.class);
            when(mock.supportedType()).thenReturn(StorageType.GDRIVE_ENC);
            return mock;
        }
    }

    @TempDir
    static Path tempDataDir;

    @DynamicPropertySource
    static void registerProperties(DynamicPropertyRegistry registry) {
        DataDirectoryInitializer.ensureDirectories(tempDataDir);
        registry.add("manhwa.data-dir", () -> tempDataDir.toAbsolutePath().toString());
    }

    @Autowired
    private GDriveEncryptedStorageProvider gdriveStorageProvider;

    @Autowired
    private LibraryCloudSyncService libraryCloudSyncService;

    @Autowired
    private IngestWorkerService ingestWorkerService;

    @Autowired
    private LibraryRepository libraryRepository;

    @Autowired
    private ChapterRepository chapterRepository;

    @Autowired
    private ChapterCoverFileRepository coverFileRepository;

    @Autowired
    private IngestJobRepository ingestJobRepository;

    @Autowired
    private ChapterCacheResolver chapterCacheResolver;

    @Autowired
    private AppProperties appProperties;

    @BeforeEach
    void setUp() {
        Mockito.reset(gdriveStorageProvider);
        when(gdriveStorageProvider.supportedType()).thenReturn(StorageType.GDRIVE_ENC);
        when(gdriveStorageProvider.isCircuitOpen()).thenReturn(false);
    }

    @Test
    void syncsLocalChaptersToGDriveAndPromotesToCache() throws Exception {
        LibraryEntity lib = new LibraryEntity();
        lib.setName("CloudSyncTestLib-" + System.nanoTime());
        lib.setType("MANGA");
        lib.setGroupingMode("AUTO_SERIES");
        lib.setDefaultStorageType("LOCAL");
        lib = libraryRepository.save(lib);

        Path ch1File = createSampleCbz(tempDataDir.resolve("watch/동기화테스트 01화.cbz"), Color.CYAN);
        Path ch2File = createSampleCbz(tempDataDir.resolve("watch/동기화테스트 02화.cbz"), Color.MAGENTA);

        assertThat(ingestWorkerService.ingestFile(lib.getId(), ch1File).getStatus()).isEqualTo("DONE");
        assertThat(ingestWorkerService.ingestFile(lib.getId(), ch2File).getStatus()).isEqualTo("DONE");

        List<ChapterEntity> beforeChapters = chapterRepository.findByLibraryIdOrderByIdAsc(lib.getId());
        assertThat(beforeChapters).hasSize(2);
        assertThat(beforeChapters).allSatisfy(ch -> {
            assertThat(ch.getStorageType()).isEqualTo("LOCAL");
            assertThat(ch.getGdriveFileId()).isNull();
            assertThat(ch.getLocalPath()).isNotBlank();
            assertThat(ch.isCached()).isFalse();
            assertThat(Files.isRegularFile(appProperties.localStorageDir().resolve(ch.getLocalPath()))).isTrue();
        });

        List<Path> originalLocalFiles = beforeChapters.stream()
                .map(ch -> appProperties.localStorageDir().resolve(ch.getLocalPath()))
                .toList();

        lib.setDefaultStorageType("GDRIVE_ENC");
        libraryRepository.save(lib);

        AtomicInteger counter = new AtomicInteger(1);
        when(gdriveStorageProvider.upload(any(Path.class), any(UploadMetadata.class)))
                .thenAnswer(invocation -> {
                    UploadMetadata meta = invocation.getArgument(1);
                    return new UploadResult(
                            StorageType.GDRIVE_ENC,
                            null,
                            "gdrive-file-" + counter.getAndIncrement(),
                            meta.encryptedName(),
                            "key-test-1",
                            2048L
                    );
                });

        int syncedCount = libraryCloudSyncService.syncLibraryToGDrive(lib.getId());
        assertThat(syncedCount).isEqualTo(2);
        verify(gdriveStorageProvider, times(2)).upload(any(Path.class), any(UploadMetadata.class));

        List<ChapterEntity> afterChapters = chapterRepository.findByLibraryIdOrderByIdAsc(lib.getId());
        assertThat(afterChapters).hasSize(2);
        assertThat(afterChapters).allSatisfy(ch -> {
            assertThat(ch.getStorageType()).isEqualTo("GDRIVE_ENC");
            assertThat(ch.getGdriveFileId()).startsWith("gdrive-file-");
            assertThat(ch.getEncryptedName()).endsWith(".enc");
            assertThat(ch.getKeyId()).isEqualTo("key-test-1");
            assertThat(ch.getLocalPath()).isNotBlank();
            assertThat(ch.isCached()).isTrue();
            assertThat(ch.isPinned()).isFalse();
            assertThat(ch.getCachedAt()).isNotBlank();
            assertThat(ch.getLastAccessedAt()).isNotBlank();

            Path cachePath = chapterCacheResolver.resolveCachePath(ch.getId(), ch.getFileFormat());
            assertThat(Files.isRegularFile(cachePath)).isTrue();
        });

        for (Path oldLocal : originalLocalFiles) {
            assertThat(Files.exists(oldLocal)).isTrue();
        }

        List<IngestJobEntity> jobs = ingestJobRepository.findByLibraryIdOrderByCreatedAtDesc(lib.getId());
        long doneCount = jobs.stream().filter(j -> "DONE".equals(j.getStatus())).count();
        assertThat(doneCount).isGreaterThanOrEqualTo(4);
    }

    @Test
    void switchesStorageTypeWithoutDuplicateUploadWhenGdriveFileIdAlreadyExists() throws Exception {
        LibraryEntity lib = new LibraryEntity();
        lib.setName("AlreadyUploadedLib-" + System.nanoTime());
        lib.setType("MANGA");
        lib.setGroupingMode("AUTO_SERIES");
        lib.setDefaultStorageType("LOCAL");
        lib = libraryRepository.save(lib);

        Path chFile = createSampleCbz(tempDataDir.resolve("watch/기존업로드 01화.cbz"), Color.ORANGE);
        assertThat(ingestWorkerService.ingestFile(lib.getId(), chFile).getStatus()).isEqualTo("DONE");

        ChapterEntity chapter = chapterRepository.findByLibraryIdOrderByIdAsc(lib.getId()).get(0);
        chapter.setGdriveFileId("existing-drive-id-999");
        chapterRepository.save(chapter);

        lib.setDefaultStorageType("GDRIVE_ENC");
        libraryRepository.save(lib);

        int syncedCount = libraryCloudSyncService.syncLibraryToGDrive(lib.getId());
        assertThat(syncedCount).isEqualTo(1);
        verifyNoInteractions(gdriveStorageProvider);

        ChapterEntity updated = chapterRepository.findById(chapter.getId()).orElseThrow();
        assertThat(updated.getStorageType()).isEqualTo("GDRIVE_ENC");
        assertThat(updated.getGdriveFileId()).isEqualTo("existing-drive-id-999");
    }

    @Test
    void skipsSyncWhenLibraryIsLocal() throws Exception {
        LibraryEntity lib = new LibraryEntity();
        lib.setName("LocalOnlyLib-" + System.nanoTime());
        lib.setType("MANGA");
        lib.setGroupingMode("AUTO_SERIES");
        lib.setDefaultStorageType("LOCAL");
        lib = libraryRepository.save(lib);

        int syncedCount = libraryCloudSyncService.syncLibraryToGDrive(lib.getId());
        assertThat(syncedCount).isZero();
        verifyNoInteractions(gdriveStorageProvider);
    }

    @Test
    void picksUpAnExactMatchingJpegEvenAfterTheOriginalZipHasBeenRemoved() throws Exception {
        Path watchDir = tempDataDir.resolve("watch/late-cover");
        LibraryEntity library = new LibraryEntity();
        library.setName("Late Cover");
        library.setWatchPath(watchDir.toString());
        library.setDeleteSourceAfterIngest(true);
        long libraryId = libraryRepository.save(library).getId();
        Path archive = createSampleCbz(watchDir.resolve("aaaa.zip"), Color.BLUE);
        Files.write(watchDir.resolve("aaaa.zip.cover.png"), createPngBytes(Color.GREEN));

        ingestWorkerService.ingestFile(libraryId, archive);
        ChapterEntity chapter = chapterRepository.findByLibraryIdOrderByIdAsc(libraryId).getFirst();
        assertThat(archive).doesNotExist();
        assertThat(coverFileRepository.findById(chapter.getId())).isEmpty();
        String firstPageCover = chapter.getCoverPath();
        assertThat(appProperties.thumbnailsDir().resolve(firstPageCover)).isRegularFile();

        ByteArrayOutputStream jpeg = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(32, 44, BufferedImage.TYPE_INT_RGB), "jpg", jpeg);
        Files.write(watchDir.resolve("aaaa.cover.jpg"), jpeg.toByteArray());
        ingestWorkerService.scanAndIngestLibraryImmediate(libraryId);

        var cover = coverFileRepository.findById(chapter.getId()).orElseThrow();
        assertThat(cover.getSuffix()).isEqualTo(".cover.jpg");
        assertThat(cover.getThumbnailPath()).isNotEqualTo(firstPageCover);
        assertThat(chapterRepository.findById(chapter.getId()).orElseThrow().getCoverPath())
                .isEqualTo(cover.getThumbnailPath());
        assertThat(Files.readAllBytes(appProperties.localStorageDir().resolve(cover.getLocalPath())))
                .isEqualTo(jpeg.toByteArray());
        ingestWorkerService.scanAndIngestLibraryImmediate(libraryId);
        assertThat(coverFileRepository.findById(chapter.getId()).orElseThrow().getLocalPath())
                .isEqualTo(cover.getLocalPath());
    }

    @Test
    void retriesFailedCoverUploadWithoutUploadingTheBookAgain() throws Exception {
        Path watchDir = tempDataDir.resolve("watch/retry-cover");
        long libraryId = createCloudWatchLibrary(watchDir, true);
        Path archive = createSampleCbz(watchDir.resolve("aaaa.zip"), Color.BLUE);
        Path sidecar = Files.write(watchDir.resolve("aaaa.cover.png"), createPngBytes(Color.ORANGE));
        AtomicInteger coverAttempts = new AtomicInteger();
        AtomicInteger archiveAttempts = new AtomicInteger();
        when(gdriveStorageProvider.upload(any(Path.class), any(UploadMetadata.class))).thenAnswer(invocation -> {
            UploadMetadata metadata = invocation.getArgument(1);
            if (metadata.originalFilename().endsWith(".cover.png")) {
                if (coverAttempts.incrementAndGet() == 1) {
                    throw new IOException("Cover upload failed");
                }
            } else {
                archiveAttempts.incrementAndGet();
            }
            return new UploadResult(StorageType.GDRIVE_ENC, null, metadata.originalFilename(),
                    metadata.encryptedName(), "test-key", 1L);
        });

        assertThat(ingestWorkerService.ingestFile(libraryId, archive).getStatus()).isEqualTo("DONE");
        ChapterEntity chapter = chapterRepository.findByLibraryIdOrderByIdAsc(libraryId).getFirst();
        assertThat(coverFileRepository.findById(chapter.getId()).orElseThrow().getGdriveFileId()).isNull();
        Files.delete(sidecar);

        assertThat(libraryCloudSyncService.syncLibraryToGDrive(libraryId)).isZero();
        assertThat(coverAttempts.get()).isEqualTo(2);
        assertThat(archiveAttempts.get()).isEqualTo(1);
        assertThat(coverFileRepository.findById(chapter.getId()).orElseThrow().getGdriveFileId())
                .isEqualTo("aaaa.cover.png");
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void uploadsAndRestoresPngBesideTheArchive(boolean initiallyCloud) throws Exception {
        Path watchDir = tempDataDir.resolve("watch/cover-round-trip-" + initiallyCloud);
        long libraryId = createCloudWatchLibrary(watchDir, true);
        if (!initiallyCloud) {
            var library = libraryRepository.findById(libraryId).orElseThrow();
            library.setDefaultStorageType("LOCAL");
            libraryRepository.save(library);
        }
        Path archive = createSampleCbz(watchDir.resolve("aaaa.zip"), Color.BLUE);
        byte[] bookBytes = Files.readAllBytes(archive);
        byte[] coverBytes = createPngBytes(Color.ORANGE);
        Path sidecar = Files.write(watchDir.resolve("aaaa.cover.png"), coverBytes);
        Map<String, byte[]> uploaded = new HashMap<>();
        when(gdriveStorageProvider.upload(any(Path.class), any(UploadMetadata.class))).thenAnswer(invocation -> {
            Path file = invocation.getArgument(0);
            UploadMetadata metadata = invocation.getArgument(1);
            uploaded.put(metadata.originalFilename(), Files.readAllBytes(file));
            return new UploadResult(StorageType.GDRIVE_ENC, null, metadata.originalFilename(),
                    metadata.encryptedName(), "test-key", Files.size(file));
        });
        doAnswer(invocation -> {
            StorageLocation location = invocation.getArgument(0);
            Files.write(invocation.getArgument(1), uploaded.get(location.gdriveFileId()));
            return null;
        }).when(gdriveStorageProvider).downloadTo(any(StorageLocation.class), any(Path.class));
        doAnswer(invocation -> {
            StorageLocation location = invocation.getArgument(0);
            Files.write(invocation.getArgument(1), uploaded.get(location.gdriveFileId()));
            return null;
        }).when(gdriveStorageProvider).downloadTo(any(StorageLocation.class), any(Path.class),
                any(StorageProvider.ProgressListener.class));

        assertThat(ingestWorkerService.ingestFile(libraryId, archive).getStatus()).isEqualTo("DONE");
        if (!initiallyCloud) {
            var library = libraryRepository.findById(libraryId).orElseThrow();
            library.setDefaultStorageType("GDRIVE_ENC");
            libraryRepository.save(library);
            assertThat(libraryCloudSyncService.syncLibraryToGDrive(libraryId)).isEqualTo(1);
        }
        assertThat(uploaded).containsEntry("aaaa.zip", bookBytes).containsEntry("aaaa.cover.png", coverBytes);
        ChapterEntity chapter = chapterRepository.findByLibraryIdOrderByIdAsc(libraryId).getFirst();
        var cover = coverFileRepository.findById(chapter.getId()).orElseThrow();
        assertThat(chapter.getCoverPath()).isEqualTo(cover.getThumbnailPath());
        assertThat(cover.getGdriveFileId()).isEqualTo("aaaa.cover.png");
        assertThat(Files.readAllBytes(sidecar)).isEqualTo(coverBytes);

        Files.delete(sidecar);
        Files.delete(appProperties.thumbnailsDir().resolve(cover.getThumbnailPath()));
        Files.delete(appProperties.localStorageDir().resolve(cover.getLocalPath()));
        Files.deleteIfExists(chapterCacheResolver.resolveChapterFilePath(chapter));
        chapterCacheResolver.restoreChapterLocally(chapter.getId());

        ChapterEntity restored = chapterRepository.findById(chapter.getId()).orElseThrow();
        Path restoredArchive = chapterCacheResolver.resolveChapterFilePath(restored);
        Path restoredCover = restoredArchive.resolveSibling(restoredArchive.getFileName().toString()
                .replaceFirst("\\.zip$", ".cover.png"));
        assertThat(restored.getStorageType()).isEqualTo("LOCAL");
        assertThat(Files.readAllBytes(restoredArchive)).isEqualTo(bookBytes);
        assertThat(Files.readAllBytes(restoredCover)).isEqualTo(coverBytes);
        assertThat(appProperties.thumbnailsDir().resolve(cover.getThumbnailPath())).isRegularFile();
        assertThat(coverFileRepository.findById(chapter.getId()).orElseThrow().getGdriveFileId()).isNull();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void keepsCompletionMarkerForReaderCacheAndRemovesOnlyMatchingMarkerOnRestore(boolean deleteImmediately)
            throws Exception {
        Path watchDir = Files.createTempDirectory(tempDataDir, "watch-markers-");
        Path original = createSampleCbz(watchDir.resolve("웹툰 01화.zip"), Color.BLUE);
        Path marker = watchDir.resolve("웹툰 01화.zip_");
        Path anotherMarker = Files.createFile(watchDir.resolve("웹툰 02화.zip_"));
        byte[] archive = Files.readAllBytes(original);
        long libraryId = createCloudWatchLibrary(watchDir, deleteImmediately);
        when(gdriveStorageProvider.upload(any(Path.class), any(UploadMetadata.class)))
                .thenAnswer(call -> {
                    UploadMetadata metadata = call.getArgument(1);
                    return new UploadResult(StorageType.GDRIVE_ENC, null, "drive-id", metadata.encryptedName(), "key", 128L);
                });

        assertThat(ingestWorkerService.scanAndIngestLibraryImmediate(libraryId))
                .extracting(IngestJobEntity::getStatus).containsExactly("DONE");
        if (!deleteImmediately) {
            assertThat(original).exists();
            assertThat(marker).doesNotExist();
            assertThat(ingestWorkerService.previewWatchCleanup(libraryId, List.of(watchDir.toString())))
                    .extracting(IngestWorkerService.CleanupTarget::status).containsExactly("READY");
            assertThat(original).exists();
            assertThat(marker).doesNotExist();
            LibraryEntity library = libraryRepository.findById(libraryId).orElseThrow();
            library.setDeleteSourceAfterIngest(true);
            libraryRepository.save(library);
            assertThat(ingestWorkerService.cleanupIngestedWatchSources(libraryId)).isEqualTo(1);
        }
        assertThat(original).doesNotExist();
        assertThat(marker).isEmptyFile();

        doAnswer(call -> {
            Files.write(call.<Path>getArgument(1), archive);
            return null;
        }).when(gdriveStorageProvider).downloadTo(
                any(StorageLocation.class), any(Path.class), any(StorageProvider.ProgressListener.class));
        ChapterEntity chapter = chapterRepository.findByLibraryIdOrderByIdAsc(libraryId).getFirst();
        byte[] cached = chapterCacheResolver.withCachedChapter(chapter.getId(), Files::readAllBytes);
        assertThat(cached).isEqualTo(archive);
        assertThat(marker).isEmptyFile();

        Files.createFile(original);
        assertThat(ingestWorkerService.scanAndIngestLibraryImmediate(libraryId)).isEmpty();
        assertThat(marker).isEmptyFile();

        Files.write(original, archive);
        assertThat(ingestWorkerService.scanAndIngestLibrary(libraryId)).isEmpty();
        assertThat(marker).isEmptyFile();
        assertThat(ingestWorkerService.scanAndIngestLibrary(libraryId))
                .extracting(IngestJobEntity::getStatus).containsExactly("SKIPPED_DUPLICATE");
        assertThat(marker).doesNotExist();
        assertThat(anotherMarker).isEmptyFile();
        assertThat(ingestWorkerService.previewWatchCleanup(libraryId, List.of(watchDir.toString()))).isEmpty();
        assertThat(ingestWorkerService.scanAndIngestLibraryImmediate(libraryId)).isEmpty();
        assertThat(ingestWorkerService.cleanupIngestedWatchSources(libraryId)).isZero();
        assertThat(Files.readAllBytes(original)).isEqualTo(archive);
        verify(gdriveStorageProvider).upload(any(Path.class), any(UploadMetadata.class));
    }

    @Test
    void retainsSourceAndCreatesNoMarkerWhenDriveUploadFails() throws Exception {
        Path watchDir = Files.createTempDirectory(tempDataDir, "failed-watch-upload-");
        Path original = createSampleCbz(watchDir.resolve("실패.zip"), Color.RED);
        long libraryId = createCloudWatchLibrary(watchDir, true);
        when(gdriveStorageProvider.upload(any(Path.class), any(UploadMetadata.class)))
                .thenThrow(new IOException("Drive unavailable"));

        assertThat(ingestWorkerService.scanLibraryWithReport(libraryId).failures())
                .singleElement().satisfies(failure -> {
                    assertThat(failure.fileName()).isEqualTo("실패.zip");
                    assertThat(failure.reason()).contains("Drive unavailable");
                });
        assertThat(original).exists();
        assertThat(watchDir.resolve("실패.zip_")).doesNotExist();
    }

    @Test
    void doesNotDeleteReplacementThatArrivesDuringDriveUpload() throws Exception {
        Path watchDir = Files.createTempDirectory(tempDataDir, "watch-upload-replacement-");
        Path original = createSampleCbz(watchDir.resolve("웹툰.zip"), Color.BLUE);
        Path replacement = createSampleCbz(watchDir.resolve("replacement.tmp"), Color.GREEN);
        byte[] replacementBytes = Files.readAllBytes(replacement);
        long libraryId = createCloudWatchLibrary(watchDir, true);
        when(gdriveStorageProvider.upload(any(Path.class), any(UploadMetadata.class))).thenAnswer(call -> {
            Files.move(replacement, original, StandardCopyOption.REPLACE_EXISTING);
            UploadMetadata metadata = call.getArgument(1);
            return new UploadResult(StorageType.GDRIVE_ENC, null, "drive-id", metadata.encryptedName(), "key", 128L);
        });

        assertThat(ingestWorkerService.scanAndIngestLibraryImmediate(libraryId))
                .extracting(IngestJobEntity::getStatus).containsExactly("DONE");
        assertThat(Files.readAllBytes(original)).isEqualTo(replacementBytes);
        assertThat(watchDir.resolve("웹툰.zip_")).doesNotExist();
    }

    private long createCloudWatchLibrary(Path watchDir, boolean deleteAfterIngest) {
        LibraryEntity library = new LibraryEntity();
        library.setName(watchDir.getFileName().toString());
        library.setType("WEBTOON");
        library.setGroupingMode("AUTO_SERIES");
        library.setDefaultStorageType("GDRIVE_ENC");
        library.setWatchPath(watchDir.toString());
        library.setDeleteSourceAfterIngest(deleteAfterIngest);
        return libraryRepository.save(library).getId();
    }

    private static Path createSampleCbz(Path target, Color color) throws IOException {
        Files.createDirectories(target.getParent());
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(target))) {
            zos.putNextEntry(new ZipEntry("001.png"));
            zos.write(createPngBytes(color));
            zos.closeEntry();
        }
        return target;
    }

    private static byte[] createPngBytes(Color color) throws IOException {
        BufferedImage img = new BufferedImage(32, 32, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setColor(color);
        g.fillRect(0, 0, 32, 32);
        g.dispose();
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        ImageIO.write(img, "png", baos);
        return baos.toByteArray();
    }
}
