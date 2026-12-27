package com.fnthero.manhwacloud.api;

import com.drew.imaging.ImageProcessingException;
import com.fnthero.manhwacloud.archive.ArchiveReader;
import com.fnthero.manhwacloud.archive.ArchiveReaderFactory;
import com.fnthero.manhwacloud.archive.PageImageDimensions;
import com.fnthero.manhwacloud.archive.ThumbnailGenerator;
import com.fnthero.manhwacloud.cache.ChapterCacheResolver;
import com.fnthero.manhwacloud.cache.ChapterDownloadTracker;
import com.fnthero.manhwacloud.cache.PageThumbnailService;
import com.fnthero.manhwacloud.config.AppProperties;
import com.fnthero.manhwacloud.domain.ChapterEntity;
import com.fnthero.manhwacloud.domain.ChapterPageEntity;
import com.fnthero.manhwacloud.domain.ChapterPageRepository;
import com.fnthero.manhwacloud.domain.ChapterRepository;
import com.fnthero.manhwacloud.domain.ReadingProgressEntity;
import com.fnthero.manhwacloud.domain.ReadingProgressId;
import com.fnthero.manhwacloud.domain.ReadingProgressRepository;
import com.fnthero.manhwacloud.domain.ReadingProgressRevisionRepository;
import com.fnthero.manhwacloud.domain.SeriesRepository;
import com.fnthero.manhwacloud.domain.UserPermission;
import com.fnthero.manhwacloud.security.UserPermissionService;
import com.fnthero.manhwacloud.security.AuthenticatedUser;
import com.fnthero.manhwacloud.security.ContentAccessService;
import com.fnthero.manhwacloud.storage.StorageLocation;
import com.fnthero.manhwacloud.storage.StorageProviderRegistry;
import com.fnthero.manhwacloud.storage.StorageType;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
public class ChapterController {

    private static final Logger log = LoggerFactory.getLogger(ChapterController.class);

    private final ChapterRepository chapterRepository;
    private final ChapterPageRepository chapterPageRepository;
    private final ReadingProgressRepository progressRepository;
    private final ReadingProgressRevisionRepository readingProgressRevisions;
    private final SeriesRepository seriesRepository;
    private final ChapterCacheResolver cacheResolver;
    private final ArchiveReaderFactory archiveReaderFactory;
    private final ThumbnailGenerator thumbnailGenerator;
    private final AppProperties appProperties;
    private final StorageProviderRegistry storageProviderRegistry;
    private final PageThumbnailService pageThumbnails;
    private final UserPermissionService permissions;
    private final ContentAccessService contentAccessService;

    public ChapterController(
            ChapterRepository chapterRepository,
            ChapterPageRepository chapterPageRepository,
            ReadingProgressRepository progressRepository,
            ReadingProgressRevisionRepository readingProgressRevisions,
            SeriesRepository seriesRepository,
            ChapterCacheResolver cacheResolver,
            ArchiveReaderFactory archiveReaderFactory,
            ThumbnailGenerator thumbnailGenerator,
            AppProperties appProperties,
            StorageProviderRegistry storageProviderRegistry,
            PageThumbnailService pageThumbnails,
            UserPermissionService permissions,
            ContentAccessService contentAccessService
    ) {
        this.chapterRepository = chapterRepository;
        this.chapterPageRepository = chapterPageRepository;
        this.progressRepository = progressRepository;
        this.readingProgressRevisions = readingProgressRevisions;
        this.seriesRepository = seriesRepository;
        this.cacheResolver = cacheResolver;
        this.archiveReaderFactory = archiveReaderFactory;
        this.thumbnailGenerator = thumbnailGenerator;
        this.appProperties = appProperties;
        this.storageProviderRegistry = storageProviderRegistry;
        this.pageThumbnails = pageThumbnails;
        this.permissions = permissions;
        this.contentAccessService = contentAccessService;
    }

    @GetMapping("/api/chapters/{id}")
    @Transactional(readOnly = true)
    public ApiDtos.ChapterDto getChapter(@PathVariable long id, Authentication authentication) {
        ChapterEntity chapter = chapterRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Chapter not found: " + id));
        contentAccessService.assertCanAccessChapter(authentication, chapter);
        long userId = resolveUserId(authentication);
        ApiDtos.ReadingProgressDto progressDto = (userId > 0)
                ? progressRepository.findById(new ReadingProgressId(userId, id))
                        .map(ApiDtos.ReadingProgressDto::from)
                        .orElse(null)
                : null;
        int archived = chapter.getContentVersion() > 1
                ? progressRepository.archivedCount(userId, id, chapter.getContentVersion() - 1) : 0;
        return ApiDtos.ChapterDto.from(chapter, progressDto,
                userId > 0 ? readingProgressRevisions.get(userId, id) : null, archived, null);
    }

    @PutMapping("/api/chapters/{id}/pin")
    public ApiDtos.ChapterDto setChapterPin(
            @PathVariable long id,
            @RequestBody PinRequest request,
            Authentication authentication
    ) {
        requireAdmin(authentication);
        if (!chapterRepository.existsById(id)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Chapter not found: " + id);
        }
        try {
            ChapterEntity updated = cacheResolver.setChapterPinned(id, request.pinned());
            long userId = resolveUserId(authentication);
            ApiDtos.ReadingProgressDto progressDto = (userId > 0)
                    ? progressRepository.findById(new ReadingProgressId(userId, id))
                            .map(ApiDtos.ReadingProgressDto::from)
                            .orElse(null)
                    : null;
            return ApiDtos.ChapterDto.from(updated, progressDto);
        } catch (IOException e) {
            log.error("Failed to update chapter pin for chapter {}", id, e);
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "챕터 고정 상태를 변경하지 못했습니다.", e);
        }
    }

    public record PinRequest(boolean pinned) {
    }

    @DeleteMapping("/api/chapters/{id}")
    public ResponseEntity<Void> deleteChapter(
            @PathVariable long id,
            @RequestParam(defaultValue = "false") boolean deleteRemote,
            Authentication authentication
    ) {
        requireAdmin(authentication);
        ChapterEntity chapter = chapterRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Chapter not found: " + id));
        if ("LOCAL".equalsIgnoreCase(chapter.getStorageType()) || chapter.isCached()) {
            try {
                Path localFile = cacheResolver.resolveChapterFilePath(chapter);
                cacheResolver.removeCachedCoverFiles(localFile);
                Files.deleteIfExists(localFile);
            } catch (IOException ignored) {
                // Best-effort cleanup
            }
        }
        if (deleteRemote && "GDRIVE_ENC".equalsIgnoreCase(chapter.getStorageType())
                && chapter.getGdriveFileId() != null && !chapter.getGdriveFileId().isBlank()) {
            try {
                storageProviderRegistry.getProvider(StorageType.GDRIVE_ENC).delete(new StorageLocation(
                        StorageType.GDRIVE_ENC, null, chapter.getGdriveFileId(), chapter.getEncryptedName(), chapter.getKeyId(), null
                ));
            } catch (Exception ignored) {
                // Best-effort remote cleanup
            }
        }
        int pages = chapter.getTotalPages();
        Long seriesId = chapter.getSeriesId();
        pageThumbnails.deleteChapterPreviews(id, deleteRemote);
        cacheResolver.deleteCoverFiles(id, deleteRemote);
        chapterRepository.delete(chapter);
        if (seriesId != null && pages > 0) {
            seriesRepository.findById(seriesId).ifPresent(series -> {
                series.setTotalPages(Math.max(0, series.getTotalPages() - pages));
                seriesRepository.save(series);
            });
        }
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/api/chapters/{id}/pages")
    public List<ApiDtos.ChapterPageDto> getChapterPages(@PathVariable long id, Authentication authentication) {
        contentAccessService.requireAccessibleChapter(authentication, id);
        return chapterPageRepository.findByChapterIdOrderByPageNumberAsc(id).stream()
                .map(ApiDtos.ChapterPageDto::from)
                .toList();
    }

    @GetMapping("/api/chapters/{id}/pages/{pageNum}")
    public ResponseEntity<byte[]> streamChapterPage(
            @PathVariable long id,
            @PathVariable int pageNum,
            @RequestParam(required = false) Long version,
            @RequestHeader(value = HttpHeaders.IF_NONE_MATCH, required = false) String ifNoneMatch,
            Authentication authentication
    ) {
        permissions.requirePermission(authentication, UserPermission.PAGE_STREAMING);
        ChapterEntity initial = contentAccessService.requireAccessibleChapter(authentication, id);
        assertContentVersion(initial, version);
        CacheControl cacheControl = CacheControl.maxAge(24, TimeUnit.HOURS).cachePrivate();
        String etag = "\"ch-v3-" + id + "-p-" + pageNum + "-" + initial.getContentVersion() + "\"";
        if (etag.equals(ifNoneMatch)) {
            return ResponseEntity.status(HttpStatus.NOT_MODIFIED).eTag(etag).cacheControl(cacheControl).build();
        }
        try {
            PageImage image = cacheResolver.withCachedChapter(id, archive -> {
                ChapterEntity chapter = contentAccessService.requireAccessibleChapter(authentication, id);
                assertContentVersion(chapter, initial.getContentVersion());
                ChapterPageEntity page = chapterPageRepository.findByChapterIdAndPageNumber(id, pageNum)
                        .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Page not found: " + pageNum));
                ByteArrayOutputStream output = new ByteArrayOutputStream();
                archiveReaderFactory.getReader(archive).extractEntry(archive, page.getEntryName(), output);
                return new PageImage(page, output.toByteArray());
            });
            var lock = cacheResolver.getChapterLock(id).readLock();
            lock.lock();
            try {
                ChapterEntity current = contentAccessService.requireAccessibleChapter(authentication, id);
                assertContentVersion(current, initial.getContentVersion());
                storePageDimensions(image.page(), image.bytes());
                pageThumbnails.saveFromPage(image.page(), image.bytes());
            } finally {
                lock.unlock();
            }
            return ResponseEntity.ok().contentType(resolveImageMediaType(image.page().getEntryName()))
                    .contentLength(image.bytes().length).eTag(etag).cacheControl(cacheControl).body(image.bytes());
        } catch (IOException e) {
            log.error("Failed to extract page image for chapter {} page {}", id, pageNum, e);
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "페이지 이미지를 불러오지 못했습니다.", e);
        }
    }

    private record PageImage(ChapterPageEntity page, byte[] bytes) {}

    static void assertContentVersion(ChapterEntity chapter, Long version) {
        if ((version != null && version != chapter.getContentVersion())
                || (version == null && chapter.getContentVersion() > 1)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "The chapter archive has changed");
        }
    }

    private void storePageDimensions(ChapterPageEntity page, byte[] image) {
        if (page.getWidth() > 0 && page.getHeight() > 0) {
            return;
        }
        try {
            PageImageDimensions.read(image, page.getEntryName()).ifPresent(size ->
                    chapterPageRepository.setDimensionsIfMissing(page.getId(), size.width(), size.height()));
        } catch (IOException | ImageProcessingException | RuntimeException e) {
            log.debug("Could not save image dimensions for chapter {} page {}", page.getChapterId(), page.getPageNumber(), e);
        }
    }

    @GetMapping("/api/chapters/{id}/pages/{pageNum}/thumbnail")
    public ResponseEntity<byte[]> getPageThumbnail(
            @PathVariable long id,
            @PathVariable int pageNum,
            @RequestParam(required = false) Long version,
            Authentication authentication
    ) {
        permissions.requirePermission(authentication, UserPermission.PAGE_STREAMING);
        ChapterEntity chapter = contentAccessService.requireAccessibleChapter(authentication, id);
        assertContentVersion(chapter, version);
        ChapterPageEntity page = chapterPageRepository.findByChapterIdAndPageNumber(id, pageNum)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Page not found: " + pageNum));
        try {
            byte[] image = pageThumbnails.readOrGenerate(page);
            assertContentVersion(contentAccessService.requireAccessibleChapter(authentication, id), chapter.getContentVersion());
            MediaType mediaType = image.length >= 12 && image[8] == 'W' && image[9] == 'E'
                    && image[10] == 'B' && image[11] == 'P'
                    ? MediaType.valueOf("image/webp") : MediaType.IMAGE_JPEG;
            return ResponseEntity.ok()
                    .contentType(mediaType)
                    .contentLength(image.length)
                    .cacheControl(CacheControl.maxAge(24, TimeUnit.HOURS).cachePrivate())
                    .body(image);
        } catch (IOException e) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Failed to generate page thumbnail", e);
        }
    }

    @RequestMapping(value = "/api/chapters/{id}/cover", method = {RequestMethod.POST, RequestMethod.PUT})
    public ResponseEntity<Void> updateChapterCover(
            @PathVariable long id,
            @Valid @RequestBody CoverUpdateRequest request,
            Authentication authentication
    ) {
        requireAdmin(authentication);
        ChapterEntity chapter = chapterRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Chapter not found: " + id));
        ChapterPageEntity page = chapterPageRepository.findByChapterIdAndPageNumber(id, request.pageNumber())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Page not found: " + request.pageNumber()));

        try {
            byte[] pageBytes = cacheResolver.withCachedChapter(id, cachedArchivePath -> {
                ArchiveReader reader = archiveReaderFactory.getReader(cachedArchivePath);
                ByteArrayOutputStream baos = new ByteArrayOutputStream();
                reader.extractEntry(cachedArchivePath, page.getEntryName(), baos);
                return baos.toByteArray();
            });

            String ext = thumbnailGenerator.isCwebpAvailable() ? ".webp" : ".jpg";
            String relativePath = "lib-" + chapter.getLibraryId() + "/" + UUID.randomUUID() + ext;
            Path targetPath = appProperties.thumbnailsDir().resolve(relativePath);
            thumbnailGenerator.generateThumbnail(new ByteArrayInputStream(pageBytes), targetPath);

            chapter.setCoverPath(relativePath);
            chapterRepository.save(chapter);

            seriesRepository.updateCoverIfUnlocked(chapter.getSeriesId(), relativePath, Instant.now().toString());

            return ResponseEntity.noContent().build();
        } catch (IOException e) {
            log.error("Failed to update cover for chapter {}", id, e);
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "챕터 표지를 업데이트하지 못했습니다.", e);
        }
    }

    @PutMapping("/api/chapters/{id}/progress")
    @Transactional
    public ApiDtos.ReadingProgressDto saveProgress(
            @PathVariable long id,
            @Valid @RequestBody ProgressUpdateRequest request,
            Authentication authentication
    ) {
        AuthenticatedUser user = requireUser(authentication);
        ChapterEntity chapter = chapterRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Chapter not found: " + id));
        contentAccessService.assertCanAccessChapter(authentication, chapter);

        assertContentVersion(chapter, request.contentVersion());
        if (request.expectedRevision() != null
                && request.expectedRevision() != readingProgressRevisions.get(user.userId(), id)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Reading progress has changed");
        }
        int effectiveTotal = request.totalPages() > 0 ? request.totalPages() : chapter.getTotalPages();
        int clampedPage = Math.max(0, request.currentPage());
        boolean completed = Boolean.TRUE.equals(request.isCompleted())
                || (effectiveTotal > 0 && clampedPage >= effectiveTotal);

        ReadingProgressId progressId = new ReadingProgressId(user.userId(), id);
        ReadingProgressEntity entity = progressRepository.findById(progressId).orElseGet(() -> {
            ReadingProgressEntity e = new ReadingProgressEntity();
            e.setId(progressId);
            return e;
        });

        String now = Instant.now().toString();
        entity.setCurrentPage(clampedPage);
        entity.setTotalPages(effectiveTotal);
        entity.setCompleted(completed);
        if (completed) {
            if (entity.getCompletedAt() == null) {
                entity.setCompletedAt(now);
            }
        } else {
            entity.setCompletedAt(null);
        }
        entity.setLastReadAt(now);

        ReadingProgressEntity saved = progressRepository.saveAndFlush(entity);
        return ApiDtos.ReadingProgressDto.from(saved, readingProgressRevisions.get(user.userId(), id));
    }

    @PostMapping("/api/chapters/{id}/prefetch")
    public ResponseEntity<Void> prefetchChapter(@PathVariable long id, Authentication authentication) {
        contentAccessService.requireAccessibleChapter(authentication, id);
        cacheResolver.prefetchChapterAsync(id);
        return ResponseEntity.accepted().build();
    }

    @GetMapping("/api/chapters/{id}/download-status")
    public ChapterDownloadTracker.DownloadStatusDto getDownloadStatus(@PathVariable long id, Authentication authentication) {
        contentAccessService.requireAccessibleChapter(authentication, id);
        return cacheResolver.getDownloadStatus(id);
    }

    @GetMapping("/api/thumbnails/{segment1}/{segment2}")
    public ResponseEntity<byte[]> getThumbnail(
            @PathVariable String segment1,
            @PathVariable String segment2,
            Authentication authentication
    ) {
        Path thumbnailsRoot = appProperties.thumbnailsDir().toAbsolutePath().normalize();
        Path resolvedFile;

        if (isNumeric(segment1) && isNumeric(segment2)) {
            long seriesId = Long.parseLong(segment1);
            long chapterId = Long.parseLong(segment2);
            Optional<ChapterEntity> chapterOpt = chapterRepository.findById(chapterId);
            if (chapterOpt.isPresent()) {
                contentAccessService.assertCanAccessChapter(authentication, chapterOpt.get());
            } else {
                seriesRepository.findById(seriesId)
                        .ifPresent(series -> contentAccessService.assertCanAccessSeries(authentication, series));
            }
            String coverPath = chapterOpt
                    .map(ChapterEntity::getCoverPath)
                    .filter(p -> p != null && !p.isBlank())
                    .orElseGet(() -> seriesRepository.findById(seriesId)
                            .map(s -> s.getCoverPath())
                            .orElse(null));
            if (coverPath == null || coverPath.isBlank()) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Thumbnail not found");
            }
            resolvedFile = thumbnailsRoot.resolve(coverPath).normalize();
        } else {
            contentAccessService.assertCanAccessThumbnailPath(authentication, segment1, segment1 + "/" + segment2);
            resolvedFile = thumbnailsRoot.resolve(segment1).resolve(segment2).normalize();
        }

        if (!resolvedFile.startsWith(thumbnailsRoot) || !Files.isRegularFile(resolvedFile)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Thumbnail not found");
        }

        try {
            byte[] bytes = Files.readAllBytes(resolvedFile);
            return ResponseEntity.ok()
                    .contentType(resolveImageMediaType(resolvedFile.getFileName().toString()))
                    .contentLength(bytes.length)
                    .cacheControl(CacheControl.maxAge(7, TimeUnit.DAYS).cachePrivate())
                    .body(bytes);
        } catch (IOException e) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Failed to read thumbnail", e);
        }
    }

    private static boolean isNumeric(String value) {
        if (value == null || value.isEmpty()) {
            return false;
        }
        for (int i = 0; i < value.length(); i++) {
            if (!Character.isDigit(value.charAt(i))) {
                return false;
            }
        }
        return true;
    }

    private static MediaType resolveImageMediaType(String filename) {
        String lower = filename != null ? filename.toLowerCase(Locale.ROOT) : "";
        if (lower.endsWith(".webp")) {
            return MediaType.parseMediaType("image/webp");
        }
        if (lower.endsWith(".png")) {
            return MediaType.IMAGE_PNG;
        }
        if (lower.endsWith(".gif")) {
            return MediaType.IMAGE_GIF;
        }
        if (lower.endsWith(".avif")) {
            return MediaType.parseMediaType("image/avif");
        }
        if (lower.endsWith(".bmp")) {
            return MediaType.parseMediaType("image/bmp");
        }
        return MediaType.IMAGE_JPEG;
    }

    private static long resolveUserId(Authentication authentication) {
        return (authentication != null && authentication.getPrincipal() instanceof AuthenticatedUser u)
                ? u.userId()
                : 0L;
    }

    private static AuthenticatedUser requireUser(Authentication authentication) {
        if (authentication == null || !(authentication.getPrincipal() instanceof AuthenticatedUser user)) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Authentication required");
        }
        return user;
    }

    private static void requireAdmin(Authentication authentication) {
        AuthenticatedUser user = requireUser(authentication);
        if (!user.isAdmin()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Administrator role required");
        }
    }

    public record CoverUpdateRequest(
            @Min(1) int pageNumber
    ) {
    }

    public record ProgressUpdateRequest(
            @Min(0) int currentPage,
            @Min(0) int totalPages,
            Boolean isCompleted,
            @Min(0) Long expectedRevision,
            @Min(1) Long contentVersion
    ) {
    }
}
