package com.fnthero.manhwacloud.ingest;

import com.fnthero.manhwacloud.archive.ArchiveEntryInfo;
import com.fnthero.manhwacloud.domain.ChapterEntity;
import com.fnthero.manhwacloud.domain.ChapterPageEntity;
import com.fnthero.manhwacloud.domain.ChapterPageRepository;
import com.fnthero.manhwacloud.domain.ChapterRepository;
import com.fnthero.manhwacloud.domain.IngestJobEntity;
import com.fnthero.manhwacloud.domain.IngestJobRepository;
import com.fnthero.manhwacloud.domain.LibraryEntity;
import com.fnthero.manhwacloud.domain.LibraryFolderEntity;
import com.fnthero.manhwacloud.domain.LibraryFolderRepository;
import com.fnthero.manhwacloud.domain.LibraryRepository;
import com.fnthero.manhwacloud.domain.ReaderSettingEntity;
import com.fnthero.manhwacloud.domain.ReaderSettingRepository;
import com.fnthero.manhwacloud.domain.SeriesEntity;
import com.fnthero.manhwacloud.domain.SeriesRepository;
import com.fnthero.manhwacloud.domain.VolumeEntity;
import com.fnthero.manhwacloud.domain.VolumeRepository;
import com.fnthero.manhwacloud.metadata.ComicInfoMetadata;
import com.fnthero.manhwacloud.metadata.ParsedFilename;
import com.fnthero.manhwacloud.metadata.SeriesTagService;
import com.fnthero.manhwacloud.storage.UploadResult;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Isolated transactional persistence helper for the 2-Phase ingest pipeline,
 * ensuring zero external file/network I/O runs inside SQLite write transactions.
 */
@Service
public class IngestPersistenceHelper {

    private static final List<String> INCOMPLETE_STATUSES = List.of("PENDING", "EXTRACTING", "UPLOADING");

    private final LibraryRepository libraryRepository;
    private final LibraryFolderRepository libraryFolderRepository;
    private final SeriesRepository seriesRepository;
    private final VolumeRepository volumeRepository;
    private final ChapterRepository chapterRepository;
    private final ChapterPageRepository chapterPageRepository;
    private final IngestJobRepository ingestJobRepository;
    private final SeriesTagService seriesTagService;
    private final ReaderSettingRepository readerSettingRepository;

    public IngestPersistenceHelper(
            LibraryRepository libraryRepository,
            LibraryFolderRepository libraryFolderRepository,
            SeriesRepository seriesRepository,
            VolumeRepository volumeRepository,
            ChapterRepository chapterRepository,
            ChapterPageRepository chapterPageRepository,
            IngestJobRepository ingestJobRepository,
            SeriesTagService seriesTagService,
            ReaderSettingRepository readerSettingRepository
    ) {
        this.libraryRepository = libraryRepository;
        this.libraryFolderRepository = libraryFolderRepository;
        this.seriesRepository = seriesRepository;
        this.volumeRepository = volumeRepository;
        this.chapterRepository = chapterRepository;
        this.chapterPageRepository = chapterPageRepository;
        this.ingestJobRepository = ingestJobRepository;
        this.seriesTagService = seriesTagService;
        this.readerSettingRepository = readerSettingRepository;
    }

    @Transactional(readOnly = true)
    public LibraryEntity getLibrary(long libraryId) {
        return libraryRepository.findById(libraryId)
                .orElseThrow(() -> new IllegalArgumentException("Library not found: " + libraryId));
    }

    @Transactional(readOnly = true)
    public List<String> getWatchPaths(LibraryEntity library) {
        List<String> folderPaths = libraryFolderRepository.findByLibraryIdOrderByIdAsc(library.getId()).stream()
                .map(LibraryFolderEntity::getPath)
                .filter(p -> p != null && !p.isBlank())
                .toList();
        if (!folderPaths.isEmpty()) {
            return folderPaths;
        }
        if (library.getWatchPath() != null && !library.getWatchPath().isBlank()) {
            return List.of(library.getWatchPath().trim());
        }
        return List.of();
    }

    @Transactional(readOnly = true)
    public Map<Long, List<String>> getWatchPathsByLibraryIds(Collection<LibraryEntity> libraries) {
        if (libraries == null || libraries.isEmpty()) {
            return Map.of();
        }
        List<Long> libraryIds = libraries.stream()
                .map(LibraryEntity::getId)
                .filter(id -> id != null)
                .distinct()
                .toList();
        Map<Long, List<String>> foldersByLibrary = new HashMap<>();
        if (!libraryIds.isEmpty()) {
            for (LibraryFolderEntity folder : libraryFolderRepository.findByLibraryIdInOrderByIdAsc(libraryIds)) {
                if (folder.getPath() != null && !folder.getPath().isBlank()) {
                    foldersByLibrary.computeIfAbsent(folder.getLibraryId(), k -> new ArrayList<>())
                            .add(folder.getPath());
                }
            }
        }
        Map<Long, List<String>> result = new HashMap<>();
        for (LibraryEntity library : libraries) {
            Long libraryId = library.getId();
            if (libraryId == null) {
                continue;
            }
            List<String> folderPaths = foldersByLibrary.get(libraryId);
            if (folderPaths != null && !folderPaths.isEmpty()) {
                result.put(libraryId, List.copyOf(folderPaths));
            } else if (library.getWatchPath() != null && !library.getWatchPath().isBlank()) {
                result.put(libraryId, List.of(library.getWatchPath().trim()));
            } else {
                result.put(libraryId, List.of());
            }
        }
        return result;
    }

    @Transactional
    public void updateLastScannedAt(long libraryId, String timestamp) {
        libraryRepository.findById(libraryId).ifPresent(library -> {
            library.setLastScannedAt(timestamp);
            libraryRepository.save(library);
        });
    }

    @Transactional(readOnly = true)
    public List<ChapterEntity> findChaptersByLibraryId(long libraryId) {
        return chapterRepository.findByLibraryIdOrderByIdAsc(libraryId);
    }

    @Transactional(readOnly = true)
    public Map<Long, String> getSeriesTitles(long libraryId) {
        return seriesRepository.findByLibraryIdOrderBySortTitleAsc(libraryId).stream()
                .collect(Collectors.toMap(SeriesEntity::getId, SeriesEntity::getTitle));
    }

    @Transactional
    public void updateMissingCoverPaths(long chapterId, String coverRelativePath) {
        ChapterEntity chapter = chapterRepository.findById(chapterId).orElse(null);
        if (chapter == null) {
            return;
        }
        if (!chapter.isCoverLocked() && (chapter.getCoverPath() == null || chapter.getCoverPath().isBlank())) {
            chapter.setCoverPath(coverRelativePath);
            chapterRepository.save(chapter);
        }
        seriesRepository.findById(chapter.getSeriesId()).ifPresent(series -> {
            if (!series.isCoverLocked() && (series.getCoverPath() == null || series.getCoverPath().isBlank())) {
                series.setCoverPath(coverRelativePath);
                seriesRepository.save(series);
            }
        });
        volumeRepository.findById(chapter.getVolumeId()).ifPresent(volume -> {
            if (!volume.isCoverLocked() && (volume.getCoverPath() == null || volume.getCoverPath().isBlank())) {
                volume.setCoverPath(coverRelativePath);
                volumeRepository.save(volume);
            }
        });
    }

    @Transactional(readOnly = true)
    public Optional<ChapterEntity> findChapterByChecksum(long libraryId, String checksum) {
        return chapterRepository.findByLibraryIdAndOriginalChecksum(libraryId, checksum);
    }

    @Transactional(readOnly = true)
    public List<IngestJobRepository.ChapterSource> getCompletedChapterSources(long libraryId) {
        return ingestJobRepository.findCompletedChapterSources(libraryId);
    }

    @Transactional(readOnly = true)
    public boolean isTrackedLocalPath(long libraryId, String normalizedPath) {
        return chapterRepository.existsByLibraryIdAndLocalPath(libraryId, normalizedPath);
    }

    @Transactional(readOnly = true)
    public String resolveRelativeDirPathForChapter(LibraryEntity library, ChapterEntity chapter) {
        List<String> watchPaths = getWatchPaths(library);
        if (!watchPaths.isEmpty()) {
            List<IngestJobEntity> jobs = ingestJobRepository.findByLibraryIdAndOriginalChecksumOrderByIdAsc(
                    library.getId(),
                    chapter.getOriginalChecksum()
            );
            for (IngestJobEntity job : jobs) {
                if (job.getSourcePath() == null || job.getSourcePath().isBlank()) {
                    continue;
                }
                for (String watchPath : watchPaths) {
                    try {
                        Path watchRoot = Path.of(watchPath).toAbsolutePath().normalize();
                        Path parent = Path.of(job.getSourcePath()).toAbsolutePath().normalize().getParent();
                        if (parent != null && parent.startsWith(watchRoot) && !parent.equals(watchRoot)) {
                            return watchRoot.relativize(parent).toString().replace('\\', '/');
                        }
                    } catch (Exception ignored) {
                        // Ignore malformed sourcePath and try fallback
                    }
                }
            }
        }
        return seriesRepository.findById(chapter.getSeriesId())
                .map(SeriesEntity::getTitle)
                .filter(title -> !title.isBlank())
                .orElse(null);
    }

    public IngestJobEntity recordSkippedDuplicate(
            long libraryId,
            String sourcePath,
            String originalFilename,
            String checksum
    ) {
        String now = Instant.now().toString();
        IngestJobEntity job = new IngestJobEntity();
        job.setLibraryId(libraryId);
        job.setSourcePath(sourcePath);
        job.setOriginalFilename(originalFilename);
        job.setOriginalChecksum(checksum);
        job.setStatus("SKIPPED_DUPLICATE");
        job.setCreatedAt(now);
        job.setUpdatedAt(now);
        return job;
    }

    @Transactional
    public IngestJobEntity createUploadingJob(
            long libraryId,
            String sourcePath,
            String originalFilename,
            String checksum,
            String plannedEncryptedName
    ) {
        IngestJobEntity job = new IngestJobEntity();
        job.setLibraryId(libraryId);
        job.setSourcePath(sourcePath);
        job.setOriginalFilename(originalFilename);
        job.setOriginalChecksum(checksum);
        job.setEncryptedName(plannedEncryptedName);
        job.setStatus("UPLOADING");
        return ingestJobRepository.save(job);
    }

    @Transactional
    public IngestJobEntity markUploaded(long jobId, UploadResult uploadResult) {
        IngestJobEntity job = ingestJobRepository.findById(jobId)
                .orElseThrow(() -> new IllegalArgumentException("IngestJob not found: " + jobId));
        job.setStatus("UPLOADED");
        job.setGdriveFileId(uploadResult.gdriveFileId());
        if (uploadResult.encryptedName() != null) {
            job.setEncryptedName(uploadResult.encryptedName());
        }
        return ingestJobRepository.save(job);
    }

    @Transactional
    public IngestJobEntity markFailed(long jobId, String errorMessage) {
        IngestJobEntity job = ingestJobRepository.findById(jobId)
                .orElseThrow(() -> new IllegalArgumentException("IngestJob not found: " + jobId));
        job.setStatus("FAILED");
        job.setRetryCount(job.getRetryCount() + 1);
        job.setErrorMessage(truncate(errorMessage, 1000));
        return ingestJobRepository.save(job);
    }

    @Transactional
    public IngestJobEntity commitIngestedChapter(
            long jobId,
            LibraryEntity library,
            Path webtoonFolder,
            String originalFilename,
            String checksum,
            long fileSize,
            String fileFormat,
            UploadResult uploadResult,
            ParsedFilename parsedFilename,
            ComicInfoMetadata comicInfo,
            List<ArchiveEntryInfo> imageEntries,
            String coverRelativePath
    ) {
        boolean isManualFlat = "MANUAL_FLAT".equalsIgnoreCase(library.getGroupingMode());
        String seriesTitle = webtoonFolder != null ? webtoonFolder.getFileName().toString()
                : resolveSeriesTitle(isManualFlat, originalFilename, parsedFilename, comicInfo);
        Double volumeNumber = resolveVolumeNumber(isManualFlat, webtoonFolder != null, parsedFilename, comicInfo);
        Double chapterNumber = resolveChapterNumber(parsedFilename, comicInfo,
                webtoonFolder != null ? parsedFilename.volumeNumber() : volumeNumber);
        String chapterTitle = webtoonFolder != null
                ? resolveWebtoonChapterTitle(originalFilename, parsedFilename, comicInfo, chapterNumber)
                : resolveChapterTitle(originalFilename, parsedFilename, comicInfo, volumeNumber, chapterNumber);

        String webtoonFolderPath = webtoonFolder == null ? null : webtoonFolder.toString();
        Optional<SeriesEntity> existingSeries = Optional.empty();
        if (webtoonFolderPath != null) {
            existingSeries = seriesRepository.findByLibraryIdAndWebtoonFolderPath(library.getId(), webtoonFolderPath);
        } else if (!isManualFlat) {
            existingSeries = seriesRepository
                    .findFirstByLibraryIdAndSourceTitleIgnoreCaseAndWebtoonFolderPathIsNullOrderByIdAsc(
                            library.getId(), seriesTitle)
                    .or(() -> seriesRepository
                            .findFirstByLibraryIdAndTitleIgnoreCaseAndSourceTitleIsNullAndWebtoonFolderPathIsNullOrderByIdAsc(
                                    library.getId(), seriesTitle));
        }
        SeriesEntity series = existingSeries.orElseGet(() -> createNewSeries(
                library.getId(), seriesTitle, webtoonFolderPath, parsedFilename, comicInfo, coverRelativePath));
        if (!series.isCoverLocked() && series.getCoverPath() == null && coverRelativePath != null) {
            series.setCoverPath(coverRelativePath);
        }

        VolumeEntity volume = volumeRepository.findBySeriesIdAndVolumeNumber(series.getId(), volumeNumber)
                .orElseGet(() -> {
                    VolumeEntity v = new VolumeEntity();
                    v.setSeriesId(series.getId());
                    v.setVolumeNumber(volumeNumber);
                    v.setName(volumeNumber == 0.0
                            ? (webtoonFolderPath != null ? "전체 회차" : "단행본")
                            : formatNumberLabel(volumeNumber) + "권");
                    v.setCoverPath(coverRelativePath);
                    return volumeRepository.save(v);
                });

        if (chapterRepository.existsByVolumeIdAndChapterNumberAndManuallyPlacedTrue(volume.getId(), chapterNumber)) {
            throw new IllegalStateException("A manually registered chapter already occupies this number");
        }
        ChapterEntity chapter = new ChapterEntity();
        chapter.setLibraryId(library.getId());
        chapter.setSeriesId(series.getId());
        chapter.setVolumeId(volume.getId());
        chapter.setChapterNumber(chapterNumber);
        chapter.setTitle(chapterTitle);
        chapter.setTotalPages(imageEntries.size());
        chapter.setFileSize(fileSize);
        chapter.setFileFormat(fileFormat);
        chapter.setStorageType(uploadResult.storageType().name());
        chapter.setLocalPath(uploadResult.localPath());
        chapter.setGdriveFileId(uploadResult.gdriveFileId());
        chapter.setEncryptedName(uploadResult.encryptedName());
        chapter.setKeyId(uploadResult.keyId());
        chapter.setOriginalFilename(originalFilename);
        chapter.setOriginalChecksum(checksum);
        chapter.setCached(false);
        chapter.setPinned(false);
        chapter.setCoverPath(coverRelativePath);
        chapter = chapterRepository.save(chapter);

        List<ChapterPageEntity> pageEntities = new ArrayList<>(imageEntries.size());
        for (int i = 0; i < imageEntries.size(); i++) {
            ArchiveEntryInfo info = imageEntries.get(i);
            ChapterPageEntity page = new ChapterPageEntity();
            page.setChapterId(chapter.getId());
            page.setPageNumber(i + 1);
            page.setEntryName(info.entryName());
            pageEntities.add(page);
        }
        chapterPageRepository.saveAll(pageEntities);

        series.setTotalPages(series.getTotalPages() + imageEntries.size());
        seriesRepository.save(series);

        if (comicInfo != null) {
            List<String> incomingTags = new ArrayList<>();
            if (comicInfo.genres() != null) {
                incomingTags.addAll(comicInfo.genres());
            }
            if (comicInfo.tags() != null) {
                incomingTags.addAll(comicInfo.tags());
            }
            if (!incomingTags.isEmpty()) {
                List<String> mergedTags = new ArrayList<>(seriesTagService.getTagsBySeriesId(series.getId()));
                mergedTags.addAll(incomingTags);
                seriesTagService.syncSeriesTags(series.getId(), mergedTags);
            }
        }

        IngestJobEntity job = ingestJobRepository.findById(jobId)
                .orElseThrow(() -> new IllegalArgumentException("IngestJob not found: " + jobId));
        job.setStatus("DONE");
        job.setErrorMessage(null);
        return ingestJobRepository.save(job);
    }

    @Transactional
    public void switchChapterStorageTypeToGDrive(long chapterId) {
        ChapterEntity chapter = chapterRepository.findById(chapterId)
                .orElseThrow(() -> new IllegalArgumentException("Chapter not found: " + chapterId));
        if (chapter.getGdriveFileId() == null || chapter.getGdriveFileId().isBlank()) {
            throw new IllegalStateException("Cannot switch chapter to GDRIVE_ENC without gdriveFileId: " + chapterId);
        }
        chapter.setStorageType("GDRIVE_ENC");
        chapterRepository.save(chapter);
    }

    @Transactional
    public void markChapterCachedAtPath(long chapterId, String localPath) {
        chapterRepository.findById(chapterId).ifPresent(chapter -> {
            String now = Instant.now().toString();
            chapter.setLocalPath(localPath);
            chapter.setCached(true);
            chapter.setPinned(false);
            if (chapter.getCachedAt() == null) {
                chapter.setCachedAt(now);
            }
            chapter.setLastAccessedAt(now);
            chapterRepository.save(chapter);
        });
    }

    @Transactional
    public void clearChapterCacheIfPathMatches(long chapterId, String expectedPath) {
        chapterRepository.findById(chapterId).ifPresent(chapter -> {
            if (expectedPath != null && expectedPath.equals(chapter.getLocalPath())) {
                chapter.setLocalPath(null);
                chapter.setCached(false);
                chapter.setCachedAt(null);
                chapterRepository.save(chapter);
            }
        });
    }

    @Transactional
    public void commitCloudSyncedChapter(long jobId, long chapterId, UploadResult uploadResult) {
        ChapterEntity chapter = chapterRepository.findById(chapterId)
                .orElseThrow(() -> new IllegalArgumentException("Chapter not found: " + chapterId));
        IngestJobEntity job = ingestJobRepository.findById(jobId)
                .orElseThrow(() -> new IllegalArgumentException("Ingest job not found: " + jobId));
        if (!java.util.Objects.equals(chapter.getOriginalChecksum(), job.getOriginalChecksum())
                || !"LOCAL".equals(chapter.getStorageType()) || chapter.getGdriveFileId() != null) {
            throw new IllegalStateException("The chapter original changed during cloud sync");
        }
        String now = Instant.now().toString();
        chapter.setStorageType("GDRIVE_ENC");
        chapter.setGdriveFileId(uploadResult.gdriveFileId());
        chapter.setEncryptedName(uploadResult.encryptedName());
        chapter.setKeyId(uploadResult.keyId());
        chapter.setCached(true);
        chapter.setPinned(false);
        chapter.setCachedAt(now);
        chapter.setLastAccessedAt(now);
        chapterRepository.save(chapter);

        job.setStatus("DONE");
        job.setErrorMessage(null);
        ingestJobRepository.save(job);
    }

    @Transactional
    public int recoverIncompleteJobs() {
        List<IngestJobEntity> stuckJobs = ingestJobRepository.findByStatusIn(INCOMPLETE_STATUSES);
        for (IngestJobEntity job : stuckJobs) {
            job.setStatus("FAILED");
            job.setRetryCount(job.getRetryCount() + 1);
            job.setErrorMessage("Recovered interrupted ingest job after restart");
        }
        if (!stuckJobs.isEmpty()) {
            ingestJobRepository.saveAll(stuckJobs);
        }
        return stuckJobs.size();
    }

    private SeriesEntity createNewSeries(
            long libraryId,
            String seriesTitle,
            String webtoonFolderPath,
            ParsedFilename parsedFilename,
            ComicInfoMetadata comicInfo,
            String coverRelativePath
    ) {
        SeriesEntity s = new SeriesEntity();
        s.setLibraryId(libraryId);
        s.setTitle(seriesTitle);
        s.setSourceTitle(seriesTitle);
        s.setSortTitle(seriesTitle.toLowerCase(Locale.ROOT));
        s.setWebtoonFolderPath(webtoonFolderPath);
        s.setAuthor(comicInfo != null && comicInfo.writer() != null ? comicInfo.writer() : parsedFilename.author());
        s.setArtist(comicInfo != null ? comicInfo.penciller() : null);
        s.setPublisher(comicInfo != null ? comicInfo.publisher() : null);
        s.setSummary(comicInfo != null ? comicInfo.summary() : null);
        s.setAgeRating(mapAgeRating(comicInfo != null ? comicInfo.ageRating() : null));
        s.setCoverPath(coverRelativePath);
        SeriesEntity saved = seriesRepository.save(s);
        if (comicInfo != null && (Boolean.TRUE.equals(comicInfo.rightToLeft()) || Boolean.TRUE.equals(comicInfo.manga()))) {
            readerSettingRepository.findByScopeTypeAndScopeIdAndUserIdAndDeviceKey("SERIES", saved.getId(), 0L, "DEFAULT")
                    .orElseGet(() -> {
                        ReaderSettingEntity setting = new ReaderSettingEntity();
                        setting.setScopeType("SERIES");
                        setting.setScopeId(saved.getId());
                        setting.setUserId(0L);
                        setting.setDeviceKey("DEFAULT");
                        setting.setReadDirection("RTL");
                        return readerSettingRepository.save(setting);
                    });
        }
        return saved;
    }

    private static String resolveSeriesTitle(
            boolean isManualFlat,
            String originalFilename,
            ParsedFilename parsedFilename,
            ComicInfoMetadata comicInfo
    ) {
        if (isManualFlat) {
            int dot = originalFilename.lastIndexOf('.');
            return dot > 0 ? originalFilename.substring(0, dot) : originalFilename;
        }
        if (comicInfo != null && comicInfo.series() != null && !comicInfo.series().isBlank()) {
            return comicInfo.series().trim();
        }
        return parsedFilename.seriesTitle();
    }

    private static Double resolveVolumeNumber(
            boolean isManualFlat,
            boolean isFolderGrouped,
            ParsedFilename parsedFilename,
            ComicInfoMetadata comicInfo
    ) {
        if (isManualFlat) {
            return 0.0;
        }
        if (comicInfo != null && comicInfo.volume() != null) {
            return comicInfo.volume();
        }
        return !isFolderGrouped && parsedFilename.volumeNumber() != null ? parsedFilename.volumeNumber() : 0.0;
    }

    private static String resolveWebtoonChapterTitle(
            String originalFilename, ParsedFilename parsedFilename, ComicInfoMetadata comicInfo, Double chapterNumber
    ) {
        if (comicInfo != null && comicInfo.title() != null && !comicInfo.title().isBlank()) {
            return comicInfo.title().trim();
        }
        if (chapterNumber == 0.0 && parsedFilename.oneShot() && (comicInfo == null || comicInfo.number() == null)) {
            return resolveChapterTitle(originalFilename, parsedFilename, comicInfo, 0.0, chapterNumber);
        }
        String label = formatNumberLabel(chapterNumber) + "화";
        return parsedFilename.chapterSubtitle() == null ? label : label + ". " + parsedFilename.chapterSubtitle();
    }

    private static Double resolveChapterNumber(
            ParsedFilename parsedFilename,
            ComicInfoMetadata comicInfo,
            Double volumeNumber
    ) {
        if (comicInfo != null && comicInfo.number() != null) {
            return comicInfo.number();
        }
        if (parsedFilename.chapterNumber() != null) {
            return parsedFilename.chapterNumber();
        }
        return volumeNumber != null ? volumeNumber : 0.0;
    }

    private static String resolveChapterTitle(
            String originalFilename,
            ParsedFilename parsedFilename,
            ComicInfoMetadata comicInfo,
            Double volumeNumber,
            Double chapterNumber
    ) {
        if (comicInfo != null && comicInfo.title() != null && !comicInfo.title().isBlank()) {
            return comicInfo.title().trim();
        }
        if (parsedFilename.chapterNumber() != null) {
            return parsedFilename.seriesTitle() + " " + formatNumberLabel(chapterNumber) + "화";
        }
        if (parsedFilename.volumeNumber() != null) {
            return parsedFilename.seriesTitle() + " " + formatNumberLabel(volumeNumber) + "권";
        }
        int dot = originalFilename.lastIndexOf('.');
        return dot > 0 ? originalFilename.substring(0, dot) : originalFilename;
    }

    private static String mapAgeRating(String raw) {
        if (raw == null || raw.isBlank()) {
            return "EVERYONE";
        }
        String upper = raw.trim().toUpperCase(Locale.ROOT);
        if (upper.contains("ADULT") || upper.contains("18") || upper.contains("X")) {
            return "ADULT";
        }
        if (upper.contains("MATURE") || upper.contains("17") || upper.contains("R")) {
            return "MATURE";
        }
        if (upper.contains("TEEN") || upper.contains("PG") || upper.contains("13")) {
            return "TEEN";
        }
        return "EVERYONE";
    }

    private static String formatNumberLabel(Double value) {
        if (value == null) {
            return "0";
        }
        if (value == Math.floor(value)) {
            return String.valueOf(value.longValue());
        }
        return value.toString();
    }

    private static String truncate(String value, int maxLen) {
        if (value == null) {
            return null;
        }
        return value.length() <= maxLen ? value : value.substring(0, maxLen);
    }
}
