package com.fnthero.manhwacloud.api;

import com.fnthero.manhwacloud.cache.ChapterCacheResolver;
import com.fnthero.manhwacloud.cache.PageThumbnailService;
import com.fnthero.manhwacloud.domain.ChapterEntity;
import com.fnthero.manhwacloud.domain.ChapterRepository;
import com.fnthero.manhwacloud.domain.ChapterThumbnailBundleEntity;
import com.fnthero.manhwacloud.domain.ChapterThumbnailBundleRepository;
import com.fnthero.manhwacloud.domain.ReadingProgressEntity;
import com.fnthero.manhwacloud.domain.ReadingProgressRepository;
import com.fnthero.manhwacloud.domain.ReadingProgressRevisionRepository;
import com.fnthero.manhwacloud.domain.SeriesEntity;
import com.fnthero.manhwacloud.domain.SeriesRepository;
import com.fnthero.manhwacloud.domain.VolumeEntity;
import com.fnthero.manhwacloud.domain.VolumeRepository;
import com.fnthero.manhwacloud.metadata.SeriesTagService;
import com.fnthero.manhwacloud.reader.ReaderSettingsResolver;
import com.fnthero.manhwacloud.security.AuthenticatedUser;
import com.fnthero.manhwacloud.security.ContentAccessService;
import com.fnthero.manhwacloud.storage.StorageLocation;
import com.fnthero.manhwacloud.storage.StorageProviderRegistry;
import com.fnthero.manhwacloud.storage.StorageType;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/series")
public class SeriesController {

    private static final Logger log = LoggerFactory.getLogger(SeriesController.class);
    private static final long MAX_COVER_BYTES = 10L * 1024L * 1024L;
    private static final Set<String> ALLOWED_COVER_EXTENSIONS = Set.of("jpg", "jpeg", "png", "webp", "gif", "bmp");
    private static final Set<String> ALLOWED_COVER_CONTENT_TYPES = Set.of(
            "image/jpeg", "image/jpg", "image/png", "image/webp", "image/gif", "image/bmp", "image/x-ms-bmp"
    );

    private final SeriesRepository seriesRepository;
    private final VolumeRepository volumeRepository;
    private final ChapterRepository chapterRepository;
    private final ReadingProgressRepository progressRepository;
    private final ReadingProgressRevisionRepository readingProgressRevisions;
    private final ReaderSettingsResolver readerSettingsResolver;
    private final ChapterCacheResolver cacheResolver;
    private final StorageProviderRegistry storageProviderRegistry;
    private final SeriesTagService seriesTagService;
    private final SmartFilterService smartFilterService;
    private final PageThumbnailService pageThumbnails;
    private final ChapterThumbnailBundleRepository thumbnailBundleRepository;
    private final ContentAccessService contentAccessService;
    private final KavitaCoverService kavitaCoverService;
    private final TransactionTemplate transactionTemplate;

    public SeriesController(
            SeriesRepository seriesRepository,
            VolumeRepository volumeRepository,
            ChapterRepository chapterRepository,
            ReadingProgressRepository progressRepository,
            ReadingProgressRevisionRepository readingProgressRevisions,
            ReaderSettingsResolver readerSettingsResolver,
            ChapterCacheResolver cacheResolver,
            StorageProviderRegistry storageProviderRegistry,
            SeriesTagService seriesTagService,
            SmartFilterService smartFilterService,
            PageThumbnailService pageThumbnails,
            ChapterThumbnailBundleRepository thumbnailBundleRepository,
            ContentAccessService contentAccessService,
            KavitaCoverService kavitaCoverService,
            PlatformTransactionManager transactionManager
    ) {
        this.seriesRepository = seriesRepository;
        this.volumeRepository = volumeRepository;
        this.chapterRepository = chapterRepository;
        this.progressRepository = progressRepository;
        this.readingProgressRevisions = readingProgressRevisions;
        this.readerSettingsResolver = readerSettingsResolver;
        this.cacheResolver = cacheResolver;
        this.storageProviderRegistry = storageProviderRegistry;
        this.seriesTagService = seriesTagService;
        this.smartFilterService = smartFilterService;
        this.pageThumbnails = pageThumbnails;
        this.thumbnailBundleRepository = thumbnailBundleRepository;
        this.contentAccessService = contentAccessService;
        this.kavitaCoverService = kavitaCoverService;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    @GetMapping
    public ResponseEntity<List<ApiDtos.SeriesDto>> listSeries(
            @RequestParam(required = false) Long libraryId,
            @RequestParam(required = false) String query,
            @RequestParam(required = false) String creator,
            @RequestParam(required = false, defaultValue = "false") boolean cacheOnly,
            @RequestParam(required = false, defaultValue = "title") String sort,
            @RequestParam(required = false) List<String> statuses,
            @RequestParam(required = false) List<String> ageRatings,
            @RequestParam(required = false) List<String> tags,
            @RequestParam(required = false) String readStatus,
            @RequestParam(required = false) Long smartFilterId,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size,
            Authentication authentication
    ) {
        long userId = resolveUserId(authentication);
        SmartFilterCriteria criteria;
        if (smartFilterId != null) {
            SmartFilterService.SmartFilterDto filter = smartFilterService.getSmartFilter(userId, smartFilterId);
            criteria = filter.criteria();
        } else {
            criteria = new SmartFilterCriteria(
                    libraryId,
                    query,
                    statuses,
                    ageRatings,
                    tags,
                    readStatus,
                    cacheOnly,
                    sort,
                    creator
            );
        }
        SmartFilterService.PagedSeriesResult paged = smartFilterService.evaluatePage(userId, criteria, page, size);
        return ResponseEntity.ok()
                .header("X-Total-Count", String.valueOf(paged.totalCount()))
                .header("X-Page", String.valueOf(paged.page()))
                .header("X-Page-Size", String.valueOf(paged.pageSize()))
                .header("X-Has-More", String.valueOf(paged.hasMore()))
                .body(paged.items());
    }

    @GetMapping("/{id}")
    @Transactional(readOnly = true)
    public ApiDtos.SeriesDetailResponseDto getSeriesDetail(
            @PathVariable long id,
            Authentication authentication
    ) {
        long userId = resolveUserId(authentication);
        SeriesEntity series = seriesRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Series not found: " + id));
        contentAccessService.assertCanAccessSeries(authentication, series);

        List<ChapterEntity> allChapters = chapterRepository.findBySeriesIdOrderByChapterNumberAsc(id);
        Map<Long, Long> revisions = userId > 0 ? readingProgressRevisions.findByUserAndSeries(userId, id) : Map.of();
        Map<Long, ApiDtos.ReadingProgressDto> progressByChapter = new HashMap<>();
        if (userId > 0 && !allChapters.isEmpty()) {
            List<Long> chapterIds = allChapters.stream().map(ChapterEntity::getId).toList();
            for (ReadingProgressEntity p : progressRepository.findByIdUserIdAndIdChapterIdIn(userId, chapterIds)) {
                progressByChapter.put(p.getId().getChapterId(), ApiDtos.ReadingProgressDto.from(p));
            }
        }

        Map<Long, Boolean> firstPages = readerSettingsResolver.firstPages(allChapters, userId);
        List<ApiDtos.ChapterDto> chapterDtos = allChapters.stream()
                .map(ch -> ApiDtos.ChapterDto.from(ch, progressByChapter.get(ch.getId()),
                        userId > 0 ? revisions.getOrDefault(ch.getId(), 0L) : null, 0, firstPages.get(ch.getId())))
                .toList();

        Map<Long, List<ChapterEntity>> chaptersByVolume = new HashMap<>();
        for (ChapterEntity ch : allChapters) {
            if (ch.getVolumeId() != null) {
                chaptersByVolume.computeIfAbsent(ch.getVolumeId(), k -> new ArrayList<>()).add(ch);
            }
        }

        List<VolumeEntity> volumes = volumeRepository.findBySeriesIdOrderByVolumeNumberAsc(id);
        List<ApiDtos.VolumeDto> volumeDtos = volumes.stream()
                .map(vol -> {
                    List<ApiDtos.ChapterDto> volChapters = chaptersByVolume.getOrDefault(vol.getId(), List.of())
                            .stream()
                            .map(ch -> ApiDtos.ChapterDto.from(ch, progressByChapter.get(ch.getId()),
                                    userId > 0 ? revisions.getOrDefault(ch.getId(), 0L) : null, 0, firstPages.get(ch.getId())))
                            .toList();
                    return ApiDtos.VolumeDto.from(vol, volChapters);
                })
                .toList();

        ReaderSettingsResolver.ResolvedSettings resolvedSettings =
                readerSettingsResolver.resolveForSeries(series.getLibraryId(), series.getId(), userId).settings();

        int cloudSyncedChapters = (int) allChapters.stream()
                .filter(ch -> "GDRIVE_ENC".equalsIgnoreCase(ch.getStorageType()))
                .count();
        List<String> tags = seriesTagService.getTagsBySeriesId(series.getId());

        return new ApiDtos.SeriesDetailResponseDto(
                ApiDtos.SeriesDto.from(series, allChapters.size(), cloudSyncedChapters, tags),
                volumeDtos,
                chapterDtos,
                resolvedSettings
        );
    }

    @PutMapping("/{id}")
    @Transactional
    public ApiDtos.SeriesDto updateSeries(
            @PathVariable long id,
            @Valid @RequestBody SeriesUpdateRequest request,
            Authentication authentication
    ) {
        requireAdmin(authentication);
        SeriesEntity series = seriesRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Series not found: " + id));
        String title = request.title().trim();
        if (series.isTitleLocked() && !Boolean.FALSE.equals(request.titleLocked()) && !series.getTitle().equals(title)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Unlock the title before editing it");
        }
        if (series.getSourceTitle() == null) {
            series.setSourceTitle(series.getTitle());
        }
        series.setTitle(title);
        if (request.titleLocked() != null) {
            series.setTitleLocked(request.titleLocked());
        }
        if (request.coverLocked() != null) {
            series.setCoverLocked(request.coverLocked());
        }
        series.setSortTitle(blankToNull(request.sortTitle()) != null ? request.sortTitle().trim().toLowerCase(Locale.ROOT) : title.toLowerCase(Locale.ROOT));
        series.setLocalizedTitle(blankToNull(request.localizedTitle()));
        series.setAuthor(blankToNull(request.author()));
        series.setArtist(blankToNull(request.artist()));
        series.setPublisher(blankToNull(request.publisher()));
        series.setSummary(blankToNull(request.summary()));
        if (blankToNull(request.publicationStatus()) != null) {
            series.setPublicationStatus(request.publicationStatus().trim().toUpperCase(Locale.ROOT));
        }
        if (blankToNull(request.ageRating()) != null) {
            series.setAgeRating(request.ageRating().trim().toUpperCase(Locale.ROOT));
        }
        SeriesEntity saved = seriesRepository.save(series);
        if (request.tags() != null) {
            seriesTagService.syncSeriesTags(saved.getId(), request.tags());
        }
        List<ChapterEntity> chapters = chapterRepository.findBySeriesIdOrderByChapterNumberAsc(saved.getId());
        int cloudSyncedChapters = (int) chapters.stream()
                .filter(ch -> "GDRIVE_ENC".equalsIgnoreCase(ch.getStorageType()))
                .count();
        List<String> tags = seriesTagService.getTagsBySeriesId(saved.getId());
        return ApiDtos.SeriesDto.from(saved, chapters.size(), cloudSyncedChapters, tags);
    }

    @PostMapping(path = "/{id}/cover", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ApiDtos.SeriesDto uploadSeriesCover(
            @PathVariable long id,
            @RequestParam("file") MultipartFile file,
            Authentication authentication
    ) {
        requireAdmin(authentication);
        if (!seriesRepository.existsById(id)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Series not found: " + id);
        }
        if (file == null || file.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Cover image file is required");
        }
        if (file.getSize() > MAX_COVER_BYTES) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "Cover exceeds 10 MiB");
        }
        String originalFilename = file.getOriginalFilename();
        if (originalFilename != null && !originalFilename.isBlank()) {
            int dot = originalFilename.lastIndexOf('.');
            if (dot < 0 || dot == originalFilename.length() - 1) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unsupported cover image extension");
            }
            String ext = originalFilename.substring(dot + 1).toLowerCase(Locale.ROOT);
            if (!ALLOWED_COVER_EXTENSIONS.contains(ext)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unsupported cover image extension: " + ext);
            }
        }
        String contentType = file.getContentType();
        if (contentType != null && !contentType.isBlank()) {
            String normalizedType = contentType.split(";", 2)[0].trim().toLowerCase(Locale.ROOT);
            if (!ALLOWED_COVER_CONTENT_TYPES.contains(normalizedType)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unsupported cover image MIME type: " + normalizedType);
            }
        }
        byte[] bytes;
        try {
            bytes = file.getBytes();
        } catch (IOException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Failed to read cover image", e);
        }
        kavitaCoverService.uploadBytes(KavitaCoverService.Target.SERIES, id, bytes, true);
        SeriesEntity saved = seriesRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Series not found: " + id));
        List<ChapterEntity> chapters = chapterRepository.findBySeriesIdOrderByChapterNumberAsc(saved.getId());
        int cloudSyncedChapters = (int) chapters.stream()
                .filter(ch -> "GDRIVE_ENC".equalsIgnoreCase(ch.getStorageType()))
                .count();
        List<String> tags = seriesTagService.getTagsBySeriesId(saved.getId());
        return ApiDtos.SeriesDto.from(saved, chapters.size(), cloudSyncedChapters, tags);
    }

    @PutMapping("/bulk")
    @Transactional
    public Map<String, Integer> updateSeriesInBulk(
            @Valid @RequestBody SeriesBulkUpdateRequest request,
            Authentication authentication
    ) {
        requireAdmin(authentication);
        Set<Long> seriesIds = Set.copyOf(request.seriesIds());
        List<SeriesEntity> series = seriesRepository.findAllById(seriesIds);
        if (series.size() != seriesIds.size()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "One or more selected series no longer exist");
        }
        List<String> addTags = request.addTags() == null ? List.of() : request.addTags();
        Set<String> removeTags = request.removeTags() == null ? Set.of() : request.removeTags().stream()
                .map(tag -> tag.trim().toLowerCase(Locale.ROOT))
                .collect(Collectors.toSet());
        boolean updateTags = !addTags.isEmpty() || !removeTags.isEmpty();
        if (request.author() == null && request.publicationStatus() == null && !updateTags) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose at least one field to update");
        }
        Map<Long, List<String>> existingTags = updateTags ? seriesTagService.getTagsBySeriesIds(seriesIds) : Map.of();
        for (SeriesEntity item : series) {
            if (request.author() != null) {
                item.setAuthor(blankToNull(request.author()));
            }
            if (request.publicationStatus() != null) {
                item.setPublicationStatus(request.publicationStatus());
            }
            if (updateTags) {
                List<String> tags = new ArrayList<>(existingTags.getOrDefault(item.getId(), List.of()));
                tags.removeIf(tag -> removeTags.contains(tag.toLowerCase(Locale.ROOT)));
                tags.addAll(addTags);
                seriesTagService.syncSeriesTags(item.getId(), tags);
            }
        }
        return Map.of("updatedCount", series.size());
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> deleteSeries(
            @PathVariable long id,
            @RequestParam(defaultValue = "false") boolean deleteRemote,
            Authentication authentication
    ) {
        requireAdmin(authentication);

        // Commit DB deletion and release the single SQLite pool connection before any file/remote I/O.
        SeriesDeletePlan deletePlan = transactionTemplate.execute(status -> {
            SeriesEntity series = seriesRepository.findById(id)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Series not found: " + id));

            List<ChapterEntity> chapters = chapterRepository.findBySeriesIdOrderByChapterNumberAsc(id);
            List<Path> localFilesToDelete = new ArrayList<>();
            List<StorageLocation> remoteLocationsToDelete = new ArrayList<>();
            List<Long> chapterIds = new ArrayList<>(chapters.size());

            for (ChapterEntity ch : chapters) {
                chapterIds.add(ch.getId());
                if ("LOCAL".equalsIgnoreCase(ch.getStorageType()) || ch.isCached()) {
                    localFilesToDelete.add(cacheResolver.resolveChapterFilePath(ch));
                }
                if (deleteRemote && "GDRIVE_ENC".equalsIgnoreCase(ch.getStorageType())
                        && ch.getGdriveFileId() != null && !ch.getGdriveFileId().isBlank()) {
                    remoteLocationsToDelete.add(new StorageLocation(
                            StorageType.GDRIVE_ENC, null, ch.getGdriveFileId(), ch.getEncryptedName(), ch.getKeyId(), null
                    ));
                }
            }

            List<StorageLocation> coverLocationsToDelete =
                    cacheResolver.collectCoverDeleteTargets(chapterIds, deleteRemote);

            if (deleteRemote && !chapterIds.isEmpty()) {
                for (ChapterThumbnailBundleEntity bundle : thumbnailBundleRepository.findAllById(chapterIds)) {
                    if (bundle.getGdriveFileId() != null && !bundle.getGdriveFileId().isBlank()) {
                        remoteLocationsToDelete.add(new StorageLocation(
                                StorageType.GDRIVE_ENC, null, bundle.getGdriveFileId(), bundle.getEncryptedName(), bundle.getKeyId(), null
                        ));
                    }
                }
            }

            seriesRepository.delete(series);
            seriesRepository.flush();

            return new SeriesDeletePlan(
                    List.copyOf(localFilesToDelete),
                    List.copyOf(coverLocationsToDelete),
                    List.copyOf(remoteLocationsToDelete),
                    List.copyOf(chapterIds)
            );
        });

        if (deletePlan != null) {
            runExternalCleanupAfterSeriesDelete(id, deletePlan);
        }

        return ResponseEntity.noContent().build();
    }

    private void runExternalCleanupAfterSeriesDelete(long seriesId, SeriesDeletePlan plan) {
        for (Path localFile : plan.localFilesToDelete()) {
            try {
                cacheResolver.removeCachedCoverFiles(localFile);
                Files.deleteIfExists(localFile);
            } catch (IOException | RuntimeException e) {
                log.warn("Failed to delete local chapter file after deleting series {}: path={}",
                        seriesId, localFile, e);
            }
        }
        cacheResolver.deleteCoverLocations(plan.coverLocationsToDelete());
        for (StorageLocation location : plan.remoteLocationsToDelete()) {
            try {
                storageProviderRegistry.getProvider(StorageType.GDRIVE_ENC).delete(location);
            } catch (Exception e) {
                log.warn("Failed to delete remote Drive file after deleting series {}: gdriveFileId={}, encryptedName={}",
                        seriesId, location.gdriveFileId(), location.encryptedName(), e);
            }
        }
        for (Long chapterId : plan.chapterIds()) {
            pageThumbnails.deleteChapterPreviews(chapterId, false);
        }
    }

    @PostMapping("/merge")
    @Transactional
    public ApiDtos.SeriesDto mergeSeries(
            @Valid @RequestBody SeriesMergeRequest request,
            Authentication authentication
    ) {
        requireAdmin(authentication);
        SeriesEntity target = seriesRepository.findById(request.targetSeriesId())
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND, "Target series not found: " + request.targetSeriesId()));

        for (Long sourceId : request.sourceSeriesIds()) {
            if (sourceId == null || sourceId.equals(target.getId())) {
                continue;
            }
            SeriesEntity source = seriesRepository.findById(sourceId)
                    .orElseThrow(() -> new ResponseStatusException(
                            HttpStatus.NOT_FOUND, "Source series not found: " + sourceId));

            List<VolumeEntity> sourceVolumes = volumeRepository.findBySeriesIdOrderByVolumeNumberAsc(sourceId);
            for (VolumeEntity sourceVol : sourceVolumes) {
                Optional<VolumeEntity> existingTargetVol = volumeRepository.findBySeriesIdAndVolumeNumber(
                        target.getId(), sourceVol.getVolumeNumber()
                );
                if (existingTargetVol.isPresent()) {
                    Long targetVolId = existingTargetVol.get().getId();
                    List<ChapterEntity> volChapters = chapterRepository.findByVolumeIdOrderByChapterNumberAsc(sourceVol.getId());
                    for (ChapterEntity ch : volChapters) {
                        ch.setSeriesId(target.getId());
                        ch.setVolumeId(targetVolId);
                        chapterRepository.save(ch);
                    }
                    volumeRepository.delete(sourceVol);
                } else {
                    sourceVol.setSeriesId(target.getId());
                    volumeRepository.save(sourceVol);
                    List<ChapterEntity> volChapters = chapterRepository.findByVolumeIdOrderByChapterNumberAsc(sourceVol.getId());
                    for (ChapterEntity ch : volChapters) {
                        ch.setSeriesId(target.getId());
                        chapterRepository.save(ch);
                    }
                }
            }

            if (!target.isCoverLocked() && (target.getCoverPath() == null || target.getCoverPath().isBlank())
                    && source.getCoverPath() != null && !source.getCoverPath().isBlank()) {
                target.setCoverPath(source.getCoverPath());
            }

            List<String> sourceTags = seriesTagService.getTagsBySeriesId(sourceId);
            if (!sourceTags.isEmpty()) {
                List<String> mergedTags = new ArrayList<>(seriesTagService.getTagsBySeriesId(target.getId()));
                mergedTags.addAll(sourceTags);
                seriesTagService.syncSeriesTags(target.getId(), mergedTags);
            }

            seriesRepository.delete(source);
        }

        List<ChapterEntity> targetChapters = chapterRepository.findBySeriesIdOrderByChapterNumberAsc(target.getId());
        int totalPages = targetChapters.stream()
                .mapToInt(ChapterEntity::getTotalPages)
                .sum();
        int cloudSyncedChapters = (int) targetChapters.stream()
                .filter(ch -> "GDRIVE_ENC".equalsIgnoreCase(ch.getStorageType()))
                .count();
        target.setTotalPages(totalPages);
        SeriesEntity saved = seriesRepository.save(target);
        return ApiDtos.SeriesDto.from(
                saved,
                targetChapters.size(),
                cloudSyncedChapters,
                seriesTagService.getTagsBySeriesId(saved.getId())
        );
    }

    private static long resolveUserId(Authentication authentication) {
        return (authentication != null && authentication.getPrincipal() instanceof AuthenticatedUser u)
                ? u.userId()
                : 0L;
    }

    private static void requireAdmin(Authentication authentication) {
        if (authentication == null || !(authentication.getPrincipal() instanceof AuthenticatedUser user)) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Authentication required");
        }
        if (!user.isAdmin()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Administrator role required");
        }
    }

    private static String blankToNull(String value) {
        return (value == null || value.isBlank()) ? null : value.trim();
    }

    private record SeriesDeletePlan(
            List<Path> localFilesToDelete,
            List<StorageLocation> coverLocationsToDelete,
            List<StorageLocation> remoteLocationsToDelete,
            List<Long> chapterIds
    ) {
    }

    public record SeriesUpdateRequest(
            @NotBlank String title,
            String sortTitle,
            String localizedTitle,
            String author,
            String artist,
            String publisher,
            String summary,
            String publicationStatus,
            String ageRating,
            List<String> tags,
            Boolean titleLocked,
            Boolean coverLocked
    ) {
    }

    public record SeriesBulkUpdateRequest(
            @NotEmpty List<@NotNull @Positive Long> seriesIds,
            String author,
            @Pattern(regexp = "ONGOING|COMPLETED|HIATUS") String publicationStatus,
            List<@NotBlank String> addTags,
            List<@NotBlank String> removeTags
    ) {
    }

    public record SeriesMergeRequest(
            @NotNull Long targetSeriesId,
            @NotEmpty List<Long> sourceSeriesIds
    ) {
    }
}
