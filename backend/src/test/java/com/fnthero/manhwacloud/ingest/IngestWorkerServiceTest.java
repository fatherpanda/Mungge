package com.fnthero.manhwacloud.ingest;

import static org.assertj.core.api.Assertions.assertThat;

import com.fnthero.manhwacloud.config.DataDirectoryInitializer;
import com.fnthero.manhwacloud.domain.ChapterEntity;
import com.fnthero.manhwacloud.domain.ChapterPageRepository;
import com.fnthero.manhwacloud.domain.ChapterRepository;
import com.fnthero.manhwacloud.domain.IngestJobEntity;
import com.fnthero.manhwacloud.domain.IngestJobRepository;
import com.fnthero.manhwacloud.domain.LibraryEntity;
import com.fnthero.manhwacloud.domain.LibraryFolderEntity;
import com.fnthero.manhwacloud.domain.LibraryFolderRepository;
import com.fnthero.manhwacloud.domain.LibraryRepository;
import com.fnthero.manhwacloud.domain.SeriesEntity;
import com.fnthero.manhwacloud.domain.SeriesRepository;
import com.fnthero.manhwacloud.domain.VolumeRepository;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@SpringBootTest
@ActiveProfiles("test")
class IngestWorkerServiceTest {

    @TempDir
    static Path tempDataDir;

    @DynamicPropertySource
    static void registerProperties(DynamicPropertyRegistry registry) {
        DataDirectoryInitializer.ensureDirectories(tempDataDir);
        registry.add("manhwa.data-dir", () -> tempDataDir.toAbsolutePath().toString());
    }

    @Autowired
    private IngestWorkerService ingestWorkerService;

    @Autowired
    private WatchFolderScanner watchFolderScanner;

    @Autowired
    private LibraryRepository libraryRepository;

    @Autowired
    private LibraryFolderRepository libraryFolderRepository;

    @Autowired
    private SeriesRepository seriesRepository;

    @Autowired
    private VolumeRepository volumeRepository;

    @Autowired
    private ChapterRepository chapterRepository;

    @Autowired
    private ChapterPageRepository chapterPageRepository;

    @Autowired
    private IngestJobRepository ingestJobRepository;

    @Test
    void ingestsAutoSeriesAndSkipsDuplicateChecksum() throws Exception {
        LibraryEntity lib = new LibraryEntity();
        lib.setName("AutoMangaLib");
        lib.setType("MANGA");
        lib.setGroupingMode("AUTO_SERIES");
        lib.setDefaultStorageType("LOCAL");
        lib = libraryRepository.save(lib);

        Path vol1 = createSampleCbz(tempDataDir.resolve("watch/슬램덩크 01권.cbz"), Color.BLUE);
        Path vol2 = createSampleCbz(tempDataDir.resolve("watch/슬램덩크 02권.cbz"), Color.RED);

        IngestJobEntity job1 = ingestWorkerService.ingestFile(lib.getId(), vol1);
        IngestJobEntity job2 = ingestWorkerService.ingestFile(lib.getId(), vol2);

        assertThat(job1.getStatus()).isEqualTo("DONE");
        assertThat(job2.getStatus()).isEqualTo("DONE");

        List<SeriesEntity> seriesList = seriesRepository.findByLibraryIdOrderBySortTitleAsc(lib.getId());
        assertThat(seriesList).hasSize(1);
        SeriesEntity slamDunk = seriesList.get(0);
        assertThat(slamDunk.getTitle()).isEqualTo("슬램덩크");
        assertThat(slamDunk.getTotalPages()).isEqualTo(4);

        assertThat(volumeRepository.findBySeriesIdOrderByVolumeNumberAsc(slamDunk.getId())).hasSize(2);
        var chapters = chapterRepository.findBySeriesIdOrderByChapterNumberAsc(slamDunk.getId());
        assertThat(chapters).hasSize(2);
        assertThat(chapterPageRepository.findByChapterIdOrderByPageNumberAsc(chapters.get(0).getId())).hasSize(2);

        int jobCountBeforeDuplicate = ingestJobRepository.findByLibraryIdOrderByCreatedAtDesc(lib.getId()).size();

        // Duplicate checksum in same library -> SKIPPED_DUPLICATE (without inserting a new row into ingest_jobs)
        IngestJobEntity dupJob = ingestWorkerService.ingestFile(lib.getId(), vol1);
        assertThat(dupJob.getStatus()).isEqualTo("SKIPPED_DUPLICATE");
        assertThat(chapterRepository.findBySeriesIdOrderByChapterNumberAsc(slamDunk.getId())).hasSize(2);
        assertThat(ingestJobRepository.findByLibraryIdOrderByCreatedAtDesc(lib.getId()))
                .hasSize(jobCountBeforeDuplicate);
    }

    @Test
    void groupsWebtoonArchivesByWatchFolderAndListsEpisodesByNumber() throws Exception {
        Path root = tempDataDir.resolve("webtoon");
        Path secondRoot = tempDataDir.resolve("webtoon-other");
        String title = "경경수의 개발만화";
        Path seriesFolder = root.resolve(title);
        createSampleCbz(seriesFolder.resolve(title + " v0002 - 2화.해커톤 예능.zip"), Color.BLUE);
        createSampleCbz(seriesFolder.resolve("1부").resolve(title + " v0001 - 1화.체크셔츠.zip"), Color.RED);
        createSampleCbz(secondRoot.resolve(title).resolve("다른 파일 v0003.zip"), Color.CYAN);
        createSampleCbz(root.resolve(title + " 10화.zip"), Color.GREEN);

        LibraryEntity library = new LibraryEntity();
        library.setName("FolderWebtoons");
        library.setType("WEBTOON");
        library.setGroupingMode("AUTO_SERIES");
        library.setDefaultStorageType("LOCAL");
        long libraryId = libraryRepository.save(library).getId();
        for (Path watchPath : List.of(root, secondRoot)) {
            LibraryFolderEntity folder = new LibraryFolderEntity();
            folder.setLibraryId(libraryId);
            folder.setPath(watchPath.toString());
            libraryFolderRepository.save(folder);
        }

        assertThat(ingestWorkerService.scanAndIngestLibraryImmediate(libraryId)).hasSize(4);
        assertThat(seriesRepository.countByLibraryId(libraryId)).isEqualTo(3);
        SeriesEntity series = seriesRepository.findByLibraryIdAndWebtoonFolderPath(libraryId, seriesFolder.toString())
                .orElseThrow();
        assertThat(series.getTitle()).isEqualTo(title);
        assertThat(chapterRepository.findBySeriesIdOrderByChapterNumberAsc(series.getId()))
                .extracting(ChapterEntity::getTitle)
                .containsExactly("1화. 체크셔츠", "2화. 해커톤 예능");
        assertThat(volumeRepository.findBySeriesIdOrderByVolumeNumberAsc(series.getId())).hasSize(1);
        SeriesEntity otherSeries = seriesRepository.findByLibraryIdAndWebtoonFolderPath(
                libraryId, secondRoot.resolve(title).toString()).orElseThrow();
        assertThat(chapterRepository.findBySeriesIdOrderByChapterNumberAsc(otherSeries.getId()))
                .extracting(ChapterEntity::getTitle).containsExactly("3화");

        createSampleCbz(seriesFolder.resolve(title + " v0003 - 3화 (1부 완결).zip"), Color.ORANGE);
        assertThat(ingestWorkerService.scanAndIngestLibraryImmediate(libraryId))
                .filteredOn(job -> "DONE".equals(job.getStatus())).hasSize(1);
        assertThat(seriesRepository.countByLibraryId(libraryId)).isEqualTo(3);
        assertThat(chapterRepository.findBySeriesIdOrderByChapterNumberAsc(series.getId()))
                .extracting(ChapterEntity::getTitle)
                .containsExactly("1화. 체크셔츠", "2화. 해커톤 예능", "3화. (1부 완결)");
    }

    @Test
    void groupsNewVolumesUnderAnEditedTitleAndKeepsTheLockedCover() throws Exception {
        LibraryEntity library = new LibraryEntity();
        library.setName("LockedMetadataLibrary");
        library.setType("MANGA");
        library.setGroupingMode("AUTO_SERIES");
        library.setDefaultStorageType("LOCAL");
        long libraryId = libraryRepository.save(library).getId();

        Path first = createSampleCbz(tempDataDir.resolve("locked-meta/원제 01권.cbz"), Color.BLUE);
        Path next = createSampleCbz(tempDataDir.resolve("locked-meta/원제 02권.cbz"), Color.RED);
        assertThat(ingestWorkerService.ingestFile(libraryId, first).getStatus()).isEqualTo("DONE");
        SeriesEntity series = seriesRepository.findByLibraryIdOrderBySortTitleAsc(libraryId).getFirst();
        series.setTitle("직접 정한 제목");
        series.setTitleLocked(true);
        series.setCoverPath(null);
        series.setCoverLocked(true);
        seriesRepository.save(series);

        assertThat(ingestWorkerService.ingestFile(libraryId, next).getStatus()).isEqualTo("DONE");
        assertThat(seriesRepository.countByLibraryId(libraryId)).isEqualTo(1);
        assertThat(chapterRepository.findBySeriesIdOrderByChapterNumberAsc(series.getId())).hasSize(2);
        SeriesEntity unchanged = seriesRepository.findById(series.getId()).orElseThrow();
        assertThat(unchanged.getTitle()).isEqualTo("직접 정한 제목");
        assertThat(unchanged.getCoverPath()).isNull();
    }

    @Test
    void ingestsManualFlatAsSeparateSeriesPerFile() throws Exception {
        LibraryEntity lib = new LibraryEntity();
        lib.setName("ManualFlatLib");
        lib.setType("MANGA");
        lib.setGroupingMode("MANUAL_FLAT");
        lib.setDefaultStorageType("LOCAL");
        lib = libraryRepository.save(lib);

        Path book1 = createSampleCbz(tempDataDir.resolve("watch/원피스 01권.cbz"), Color.GREEN);
        Path book2 = createSampleCbz(tempDataDir.resolve("watch/원피스 02권.cbz"), Color.YELLOW);

        assertThat(ingestWorkerService.ingestFile(lib.getId(), book1).getStatus()).isEqualTo("DONE");
        assertThat(ingestWorkerService.ingestFile(lib.getId(), book2).getStatus()).isEqualTo("DONE");

        List<SeriesEntity> seriesList = seriesRepository.findByLibraryIdOrderBySortTitleAsc(lib.getId());
        assertThat(seriesList).hasSize(2);
    }

    @Test
    void watchFolderScannerIgnoresTempFilesAndRequiresTwoStablePasses() throws Exception {
        Path scanDir = tempDataDir.resolve("watch-scan-test");
        Files.createDirectories(scanDir);
        Files.writeString(scanDir.resolve("downloading.cbz.part"), "partial");
        Files.writeString(scanDir.resolve(".hidden.cbz"), "hidden");
        Path stable = createSampleCbz(scanDir.resolve("ready.cbz"), Color.CYAN);

        // Pass 1: records snapshot, emits nothing
        assertThat(watchFolderScanner.scanReadyFiles(scanDir)).isEmpty();
        // Pass 2: unchanged (size, mtime) -> emits stable archive only
        assertThat(watchFolderScanner.scanReadyFiles(scanDir)).containsExactly(stable.toAbsolutePath().normalize());
    }

    @Test
    void scanAndIngestLibraryImmediateScansMultipleFoldersAndUpdatesLastScannedAt() throws Exception {
        Path folderA = tempDataDir.resolve("multi-folder-a");
        Path folderB = tempDataDir.resolve("multi-folder-b");
        createSampleCbz(folderA.resolve("나루토 01권.cbz"), Color.ORANGE);
        createSampleCbz(folderB.resolve("블리치 01권.cbz"), Color.MAGENTA);

        LibraryEntity lib = new LibraryEntity();
        lib.setName("MultiFolderLib");
        lib.setType("MANGA");
        lib.setGroupingMode("AUTO_SERIES");
        lib.setDefaultStorageType("LOCAL");
        lib.setWatchPath(folderA.toAbsolutePath().toString());
        lib = libraryRepository.save(lib);

        LibraryFolderEntity f1 = new LibraryFolderEntity();
        f1.setLibraryId(lib.getId());
        f1.setPath(folderA.toAbsolutePath().toString());
        LibraryFolderEntity f2 = new LibraryFolderEntity();
        f2.setLibraryId(lib.getId());
        f2.setPath(folderB.toAbsolutePath().toString());
        libraryFolderRepository.saveAll(List.of(f1, f2));

        List<IngestJobEntity> jobs = ingestWorkerService.scanAndIngestLibraryImmediate(lib.getId());
        assertThat(jobs).hasSize(2);
        assertThat(jobs).allSatisfy(job -> assertThat(job.getEncryptedName()).isNull());
        assertThat(seriesRepository.findByLibraryIdOrderBySortTitleAsc(lib.getId())).hasSize(2);

        LibraryEntity updated = libraryRepository.findById(lib.getId()).orElseThrow();
        assertThat(updated.getLastScannedAt()).isNotBlank();
    }

    @Test
    void reportsPartialScanResultsAndPreviewsWithoutDeletingOriginals() throws Exception {
        Path watchDir = Files.createTempDirectory(tempDataDir, "scan-report-");
        Path broken = Files.writeString(watchDir.resolve("00-broken.zip"), "invalid archive");
        Path first = createSampleCbz(watchDir.resolve("작품 01권.zip"), Color.BLUE);
        Path second = createSampleCbz(watchDir.resolve("작품 02권.zip"), Color.RED);
        Path duplicate = Files.copy(first, watchDir.resolve("작품 03권 중복.zip"));

        LibraryEntity library = new LibraryEntity();
        library.setName("Scan Report");
        library.setType("MANGA");
        library.setGroupingMode("AUTO_SERIES");
        library.setDefaultStorageType("LOCAL");
        library.setWatchPath(watchDir.toString());
        long libraryId = libraryRepository.save(library).getId();

        LibraryScanReport report = ingestWorkerService.scanLibraryWithReport(libraryId);
        assertThat(report.processedCount()).isEqualTo(4);
        assertThat(report.newSeriesCount()).isEqualTo(1);
        assertThat(report.registered()).hasSize(2).allSatisfy(item -> {
            assertThat(item.seriesTitle()).isEqualTo("작품");
            assertThat(item.chapterId()).isPositive();
            assertThat(item.chapterTitle()).isNotBlank();
            assertThat(item.newSeries()).isTrue();
        });
        assertThat(report.duplicates()).extracting(LibraryScanReport.FileResult::fileName)
                .containsExactly(duplicate.getFileName().toString());
        assertThat(report.failures()).singleElement().satisfies(item -> {
            assertThat(item.fileName()).isEqualTo(broken.getFileName().toString());
            assertThat(item.reason()).isNotBlank();
        });

        Path pending = createSampleCbz(watchDir.resolve("작품 04권.zip"), Color.GREEN);
        List<IngestWorkerService.CleanupTarget> preview =
                ingestWorkerService.previewWatchCleanup(libraryId, List.of(watchDir.toString()));
        assertThat(preview.stream().filter(target -> "READY".equals(target.status())))
                .extracting(IngestWorkerService.CleanupTarget::sourcePath)
                .containsExactlyInAnyOrder(first.toString(), second.toString(), duplicate.toString());
        assertThat(preview.stream().filter(target -> "AFTER_INGEST".equals(target.status())))
                .extracting(IngestWorkerService.CleanupTarget::sourcePath)
                .contains(pending.toString());
        assertThat(List.of(first, second, duplicate, pending, broken)).allSatisfy(path -> assertThat(path).exists());
        assertThat(ingestWorkerService.scanLibraryWithReport(libraryId).newSeriesCount()).isZero();
    }

    @Test
    void cleanupIngestedWatchSourcesDeletesPreviouslyIngestedOriginalsWhenOptionLaterEnabled() throws Exception {
        Path watchDir = tempDataDir.resolve("late-delete-watch");
        Path sourceFile = createSampleCbz(watchDir.resolve("원피스 01권.cbz"), Color.CYAN);

        LibraryEntity lib = new LibraryEntity();
        lib.setName("LateDeleteLib");
        lib.setType("MANGA");
        lib.setGroupingMode("AUTO_SERIES");
        lib.setDefaultStorageType("LOCAL");
        lib.setWatchPath(watchDir.toAbsolutePath().toString());
        lib.setDeleteSourceAfterIngest(false);
        lib = libraryRepository.save(lib);

        List<IngestJobEntity> initialJobs = ingestWorkerService.scanAndIngestLibraryImmediate(lib.getId());
        assertThat(initialJobs).hasSize(1);
        assertThat(Files.exists(sourceFile)).isTrue();

        lib.setDeleteSourceAfterIngest(true);
        libraryRepository.save(lib);

        int deleted = ingestWorkerService.cleanupIngestedWatchSources(lib.getId());
        assertThat(deleted).isEqualTo(1);
        assertThat(Files.exists(sourceFile)).isFalse();
    }

    private static Path createSampleCbz(Path target, Color color) throws IOException {
        Files.createDirectories(target.getParent());
        byte[] page1 = createPng(200, 300, color);
        byte[] page2 = createPng(200, 300, color.darker());
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(target))) {
            zos.putNextEntry(new ZipEntry("01.png"));
            zos.write(page1);
            zos.closeEntry();
            zos.putNextEntry(new ZipEntry("02.png"));
            zos.write(page2);
            zos.closeEntry();
        }
        return target;
    }

    private static byte[] createPng(int w, int h, Color color) throws IOException {
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setColor(color);
        g.fillRect(0, 0, w, h);
        g.dispose();
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        ImageIO.write(img, "png", baos);
        return baos.toByteArray();
    }
}
