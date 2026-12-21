package com.fnthero.manhwacloud.api;

import com.fnthero.manhwacloud.archive.ArchiveReaderFactory;
import com.fnthero.manhwacloud.cache.ChapterCacheResolver;
import com.fnthero.manhwacloud.config.AppProperties;
import com.fnthero.manhwacloud.domain.ChapterEntity;
import com.fnthero.manhwacloud.domain.ChapterPageEntity;
import com.fnthero.manhwacloud.domain.ChapterPageRepository;
import com.fnthero.manhwacloud.domain.ChapterRepository;
import com.fnthero.manhwacloud.domain.ReadingProgressEntity;
import com.fnthero.manhwacloud.domain.ReadingProgressId;
import com.fnthero.manhwacloud.domain.ReadingProgressRepository;
import com.fnthero.manhwacloud.domain.SeriesEntity;
import com.fnthero.manhwacloud.domain.SeriesRepository;
import com.fnthero.manhwacloud.domain.UserEntity;
import com.fnthero.manhwacloud.domain.UserPermission;
import com.fnthero.manhwacloud.domain.UserRepository;
import com.fnthero.manhwacloud.security.AuthController;
import com.fnthero.manhwacloud.security.AuthenticatedUser;
import com.fnthero.manhwacloud.security.ContentAccessService;
import com.fnthero.manhwacloud.security.ContentAccessService.AccessContext;
import com.fnthero.manhwacloud.security.UserPermissionService;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Base64;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.FileSystemResource;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * Komga v1 compatible minimal REST API for Mihon / Tachiyomi clients.
 * Authentication uses per-user OPDS/API key via {@code X-API-Key} header
 * or HTTP Basic auth (password or username field).
 */
@RestController
@RequestMapping("/api/v1")
public class MihonCompatController {

    private static final Logger log = LoggerFactory.getLogger(MihonCompatController.class);
    private static final int DEFAULT_PAGE_SIZE = 20;
    private static final int MAX_PAGE_SIZE = 500;
    private static final String API_KEY_PATTERN = "[A-Za-z0-9_-]{32}";

    private final SeriesRepository seriesRepository;
    private final ChapterRepository chapterRepository;
    private final ChapterPageRepository chapterPageRepository;
    private final ReadingProgressRepository progressRepository;
    private final UserRepository userRepository;
    private final ContentAccessService contentAccessService;
    private final UserPermissionService permissionService;
    private final ChapterCacheResolver cacheResolver;
    private final ArchiveReaderFactory archiveReaderFactory;
    private final AppProperties appProperties;

    public MihonCompatController(
            SeriesRepository seriesRepository,
            ChapterRepository chapterRepository,
            ChapterPageRepository chapterPageRepository,
            ReadingProgressRepository progressRepository,
            UserRepository userRepository,
            ContentAccessService contentAccessService,
            UserPermissionService permissionService,
            ChapterCacheResolver cacheResolver,
            ArchiveReaderFactory archiveReaderFactory,
            AppProperties appProperties
    ) {
        this.seriesRepository = seriesRepository;
        this.chapterRepository = chapterRepository;
        this.chapterPageRepository = chapterPageRepository;
        this.progressRepository = progressRepository;
        this.userRepository = userRepository;
        this.contentAccessService = contentAccessService;
        this.permissionService = permissionService;
        this.cacheResolver = cacheResolver;
        this.archiveReaderFactory = archiveReaderFactory;
        this.appProperties = appProperties;
    }

    @GetMapping("/users/me")
    public UserMeDto getMe(
            @RequestHeader(value = "X-API-Key", required = false) String apiKeyHeader,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader
    ) {
        UserEntity user = authenticate(apiKeyHeader, authHeader);
        AccessContext context = accessContext(user);
        List<String> roles = "ADMIN".equalsIgnoreCase(user.getRole())
                ? List.of("USER", "ADMIN")
                : List.of("USER");
        return new UserMeDto(
                String.valueOf(user.getId()),
                user.getUsername(),
                roles,
                context.admin() || context.allowedLibraryIds().isEmpty()
        );
    }

    @GetMapping("/series")
    @Transactional(readOnly = true)
    public PageResponse<SeriesDto> listSeries(
            @RequestHeader(value = "X-API-Key", required = false) String apiKeyHeader,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "" + DEFAULT_PAGE_SIZE) int size,
            @RequestParam(required = false) String search,
            @RequestParam(name = "library_id", required = false) List<Long> libraryIds
    ) {
        UserEntity user = authenticate(apiKeyHeader, authHeader);
        AccessContext context = accessContext(user);
        String needle = (search == null || search.isBlank()) ? null : search.trim().toLowerCase(Locale.ROOT);
        Set<Long> libFilter = (libraryIds == null || libraryIds.isEmpty()) ? Set.of() : Set.copyOf(libraryIds);

        List<SeriesEntity> filtered = seriesRepository.findAll().stream()
                .filter(context::canAccessSeries)
                .filter(s -> libFilter.isEmpty() || libFilter.contains(s.getLibraryId()))
                .filter(s -> matchesSearch(s, needle))
                .sorted(Comparator.comparing(
                                (SeriesEntity s) -> s.getSortTitle() != null ? s.getSortTitle() : s.getTitle(),
                                String.CASE_INSENSITIVE_ORDER)
                        .thenComparing(SeriesEntity::getId))
                .toList();

        int effectiveSize = clampPageSize(size);
        int effectivePage = Math.max(0, page);
        int fromIndex = Math.min(effectivePage * effectiveSize, filtered.size());
        int toIndex = Math.min(fromIndex + effectiveSize, filtered.size());
        List<SeriesDto> content = filtered.subList(fromIndex, toIndex).stream()
                .map(s -> toSeriesDto(s, user.getId()))
                .toList();

        return PageResponse.of(content, filtered.size(), effectivePage, effectiveSize);
    }

    @GetMapping("/series/{id}")
    @Transactional(readOnly = true)
    public SeriesDto getSeries(
            @PathVariable long id,
            @RequestHeader(value = "X-API-Key", required = false) String apiKeyHeader,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader
    ) {
        UserEntity user = authenticate(apiKeyHeader, authHeader);
        SeriesEntity series = requireAccessibleSeries(accessContext(user), id);
        return toSeriesDto(series, user.getId());
    }

    @GetMapping("/series/{id}/books")
    @Transactional(readOnly = true)
    public PageResponse<BookDto> listSeriesBooks(
            @PathVariable long id,
            @RequestHeader(value = "X-API-Key", required = false) String apiKeyHeader,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "" + DEFAULT_PAGE_SIZE) int size
    ) {
        UserEntity user = authenticate(apiKeyHeader, authHeader);
        SeriesEntity series = requireAccessibleSeries(accessContext(user), id);
        List<ChapterEntity> chapters = chapterRepository.findBySeriesIdOrderByChapterNumberAsc(id).stream()
                .sorted(Comparator.comparing(ChapterEntity::getChapterNumber).thenComparing(ChapterEntity::getId))
                .toList();

        int effectiveSize = clampPageSize(size);
        int effectivePage = Math.max(0, page);
        int fromIndex = Math.min(effectivePage * effectiveSize, chapters.size());
        int toIndex = Math.min(fromIndex + effectiveSize, chapters.size());
        List<ChapterEntity> slice = chapters.subList(fromIndex, toIndex);

        Map<Long, ReadingProgressEntity> progressByChapter = loadProgressMap(
                user.getId(), slice.stream().map(ChapterEntity::getId).toList());
        List<BookDto> content = slice.stream()
                .map(ch -> toBookDto(ch, series.getTitle(), progressByChapter.get(ch.getId())))
                .toList();

        return PageResponse.of(content, chapters.size(), effectivePage, effectiveSize);
    }

    @GetMapping("/books/{id}")
    @Transactional(readOnly = true)
    public BookDto getBook(
            @PathVariable long id,
            @RequestHeader(value = "X-API-Key", required = false) String apiKeyHeader,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader
    ) {
        UserEntity user = authenticate(apiKeyHeader, authHeader);
        ChapterEntity chapter = requireAccessibleChapter(accessContext(user), id);
        String seriesTitle = seriesRepository.findById(chapter.getSeriesId())
                .map(SeriesEntity::getTitle)
                .orElse("");
        ReadingProgressEntity progress = progressRepository.findById(new ReadingProgressId(user.getId(), id))
                .orElse(null);
        return toBookDto(chapter, seriesTitle, progress);
    }

    @GetMapping("/books/{id}/pages")
    @Transactional(readOnly = true)
    public List<PageDto> getBookPages(
            @PathVariable long id,
            @RequestHeader(value = "X-API-Key", required = false) String apiKeyHeader,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader
    ) {
        UserEntity user = authenticate(apiKeyHeader, authHeader);
        requireAccessibleChapter(accessContext(user), id);
        return chapterPageRepository.findByChapterIdOrderByPageNumberAsc(id).stream()
                .map(p -> new PageDto(
                        p.getPageNumber(),
                        p.getEntryName(),
                        resolveImageMediaType(p.getEntryName()).toString(),
                        p.getWidth(),
                        p.getHeight()
                ))
                .toList();
    }

    @GetMapping("/books/{id}/pages/{pageNum}")
    public ResponseEntity<byte[]> streamBookPage(
            @PathVariable long id,
            @PathVariable int pageNum,
            @RequestHeader(value = "X-API-Key", required = false) String apiKeyHeader,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader
    ) {
        UserEntity user = authenticate(apiKeyHeader, authHeader);
        permissionService.requirePermission(user, UserPermission.PAGE_STREAMING);
        requireAccessibleChapter(accessContext(user), id);

        try {
            PageImage image = cacheResolver.withCachedChapter(id, archive -> {
                ChapterPageEntity page = chapterPageRepository.findByChapterIdAndPageNumber(id, pageNum)
                        .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Page not found: " + pageNum));
                ByteArrayOutputStream output = new ByteArrayOutputStream();
                archiveReaderFactory.getReader(archive).extractEntry(archive, page.getEntryName(), output);
                return new PageImage(page, output.toByteArray());
            });
            return ResponseEntity.ok()
                    .contentType(resolveImageMediaType(image.page().getEntryName()))
                    .contentLength(image.bytes().length)
                    .cacheControl(CacheControl.maxAge(24, TimeUnit.HOURS).cachePrivate())
                    .body(image.bytes());
        } catch (IOException e) {
            log.error("Failed to extract page image for book {} page {}", id, pageNum, e);
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Failed to read page image", e);
        }
    }

    @GetMapping("/books/{id}/thumbnail")
    @Transactional(readOnly = true)
    public ResponseEntity<FileSystemResource> getBookThumbnail(
            @PathVariable long id,
            @RequestHeader(value = "X-API-Key", required = false) String apiKeyHeader,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader
    ) throws IOException {
        UserEntity user = authenticate(apiKeyHeader, authHeader);
        ChapterEntity chapter = requireAccessibleChapter(accessContext(user), id);
        String relativePath = chapter.getCoverPath();
        if (relativePath == null || relativePath.isBlank()) {
            relativePath = seriesRepository.findById(chapter.getSeriesId())
                    .map(SeriesEntity::getCoverPath)
                    .orElse(null);
        }
        return serveThumbnail(relativePath);
    }

    @PatchMapping("/books/{id}/read-progress")
    @Transactional
    public ResponseEntity<Void> updateReadProgress(
            @PathVariable long id,
            @RequestBody(required = false) ReadProgressPatchRequest request,
            @RequestHeader(value = "X-API-Key", required = false) String apiKeyHeader,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader
    ) {
        UserEntity user = authenticate(apiKeyHeader, authHeader);
        ChapterEntity chapter = requireAccessibleChapter(accessContext(user), id);

        ReadingProgressId progressId = new ReadingProgressId(user.getId(), id);
        ReadingProgressEntity entity = progressRepository.findById(progressId).orElseGet(() -> {
            ReadingProgressEntity e = new ReadingProgressEntity();
            e.setId(progressId);
            return e;
        });

        int effectiveTotal = chapter.getTotalPages();
        Integer requestedPage = request != null ? request.page() : null;
        Boolean requestedCompleted = request != null ? request.completed() : null;

        int currentPage = requestedPage != null ? Math.max(0, requestedPage) : entity.getCurrentPage();
        boolean completed;
        if (Boolean.TRUE.equals(requestedCompleted)) {
            completed = true;
            if (effectiveTotal > 0) {
                currentPage = effectiveTotal;
            }
        } else if (Boolean.FALSE.equals(requestedCompleted)) {
            completed = false;
        } else {
            completed = effectiveTotal > 0 && currentPage >= effectiveTotal;
        }

        String now = Instant.now().toString();
        entity.setCurrentPage(currentPage);
        entity.setTotalPages(effectiveTotal);
        entity.setCompleted(completed);
        entity.setCompletedAt(completed ? (entity.getCompletedAt() != null ? entity.getCompletedAt() : now) : null);
        entity.setLastReadAt(now);
        progressRepository.saveAndFlush(entity);

        return ResponseEntity.noContent().build();
    }

    private UserEntity authenticate(String apiKeyHeader, String authHeader) {
        UserEntity user = resolveUser(apiKeyHeader, authHeader);
        permissionService.requirePermission(user, UserPermission.OPDS_ACCESS);
        return user;
    }

    private UserEntity resolveUser(String apiKeyHeader, String authHeader) {
        if (apiKeyHeader != null && !apiKeyHeader.isBlank()) {
            return lookupByApiKey(apiKeyHeader.trim())
                    .orElseThrow(MihonCompatController::unauthorized);
        }
        if (authHeader != null && authHeader.regionMatches(true, 0, "Basic ", 0, 6)) {
            String encoded = authHeader.substring(6).trim();
            String decoded;
            try {
                decoded = new String(Base64.getDecoder().decode(encoded), StandardCharsets.UTF_8);
            } catch (IllegalArgumentException e) {
                throw unauthorized();
            }
            int sep = decoded.indexOf(':');
            if (sep >= 0) {
                String usernamePart = decoded.substring(0, sep);
                String passwordPart = decoded.substring(sep + 1);
                Optional<UserEntity> byPassword = lookupByApiKey(passwordPart);
                if (byPassword.isPresent()) {
                    return byPassword.get();
                }
                Optional<UserEntity> byUsername = lookupByApiKey(usernamePart);
                if (byUsername.isPresent()) {
                    return byUsername.get();
                }
            }
        }
        throw unauthorized();
    }

    private Optional<UserEntity> lookupByApiKey(String candidate) {
        if (candidate == null || !candidate.matches(API_KEY_PATTERN)) {
            return Optional.empty();
        }
        return userRepository.findByApiKeyHash(AuthController.sha256Hex(candidate));
    }

    private AccessContext accessContext(UserEntity user) {
        return contentAccessService.resolveContext(new AuthenticatedUser(
                user.getId(), user.getUsername(), user.getRole(), user.getMaxAgeRating()));
    }

    private SeriesEntity requireAccessibleSeries(AccessContext context, long seriesId) {
        SeriesEntity series = seriesRepository.findById(seriesId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Series not found: " + seriesId));
        if (!context.canAccessSeries(series)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Access denied to this series");
        }
        return series;
    }

    private ChapterEntity requireAccessibleChapter(AccessContext context, long chapterId) {
        ChapterEntity chapter = chapterRepository.findById(chapterId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Book not found: " + chapterId));
        if (!context.canAccessLibrary(chapter.getLibraryId())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Access denied to this book");
        }
        if (chapter.getSeriesId() != null) {
            seriesRepository.findById(chapter.getSeriesId()).ifPresent(series -> {
                if (!context.canAccessSeries(series)) {
                    throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Access denied to this book");
                }
            });
        }
        return chapter;
    }

    private ResponseEntity<FileSystemResource> serveThumbnail(String relativePath) throws IOException {
        if (relativePath == null || relativePath.isBlank()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Thumbnail not found");
        }
        Path root = appProperties.thumbnailsDir().toRealPath();
        Path candidate = root.resolve(relativePath).normalize();
        if (!candidate.startsWith(root) || !Files.isRegularFile(candidate) || !candidate.toRealPath().startsWith(root)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Thumbnail not found");
        }
        MediaType mediaType = resolveImageMediaType(relativePath);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .contentType(mediaType)
                .body(new FileSystemResource(candidate));
    }

    private SeriesDto toSeriesDto(SeriesEntity series, long userId) {
        List<ChapterEntity> chapters = chapterRepository.findBySeriesIdOrderByChapterNumberAsc(series.getId());
        Map<Long, ReadingProgressEntity> progressMap = loadProgressMap(
                userId, chapters.stream().map(ChapterEntity::getId).toList());
        int readCount = 0;
        int inProgressCount = 0;
        for (ChapterEntity ch : chapters) {
            ReadingProgressEntity p = progressMap.get(ch.getId());
            if (p != null) {
                if (p.isCompleted()) {
                    readCount++;
                } else if (p.getCurrentPage() > 0) {
                    inProgressCount++;
                }
            }
        }
        int unreadCount = Math.max(0, chapters.size() - readCount - inProgressCount);
        SeriesMetadataDto metadata = new SeriesMetadataDto(
                series.getPublicationStatus() != null ? series.getPublicationStatus() : "ONGOING",
                series.getTitle(),
                series.getSortTitle() != null ? series.getSortTitle() : series.getTitle(),
                series.getSummary() != null ? series.getSummary() : "",
                series.getPublisher() != null ? series.getPublisher() : "",
                mapAgeRating(series.getAgeRating()),
                List.of(),
                List.of()
        );
        return new SeriesDto(
                String.valueOf(series.getId()),
                String.valueOf(series.getLibraryId()),
                series.getTitle(),
                "",
                series.getCreatedAt(),
                series.getUpdatedAt(),
                chapters.size(),
                readCount,
                unreadCount,
                inProgressCount,
                metadata
        );
    }

    private BookDto toBookDto(ChapterEntity chapter, String seriesTitle, ReadingProgressEntity progress) {
        double num = chapter.getChapterNumber() != null ? chapter.getChapterNumber() : 0.0;
        String numStr = (num == Math.rint(num)) ? String.valueOf((long) num) : String.valueOf(num);
        ReadProgressDto readProgress = progress == null
                ? null
                : new ReadProgressDto(
                        progress.getCurrentPage(),
                        progress.isCompleted(),
                        progress.getLastReadAt(),
                        progress.getLastReadAt(),
                        progress.getLastReadAt()
                );
        return new BookDto(
                String.valueOf(chapter.getId()),
                String.valueOf(chapter.getSeriesId()),
                seriesTitle,
                String.valueOf(chapter.getLibraryId()),
                chapter.getTitle(),
                "",
                num,
                chapter.getCreatedAt(),
                chapter.getUpdatedAt(),
                chapter.getFileSize(),
                formatSize(chapter.getFileSize()),
                new BookMediaDto("READY", ChapterDownloadController.mediaType(chapter), chapter.getTotalPages()),
                new BookMetadataDto(chapter.getTitle(), numStr, num),
                readProgress
        );
    }

    private Map<Long, ReadingProgressEntity> loadProgressMap(long userId, List<Long> chapterIds) {
        if (chapterIds.isEmpty()) {
            return Map.of();
        }
        return progressRepository.findByIdUserIdAndIdChapterIdIn(userId, chapterIds).stream()
                .collect(Collectors.toMap(p -> p.getId().getChapterId(), Function.identity()));
    }

    private static boolean matchesSearch(SeriesEntity series, String needle) {
        if (needle == null) {
            return true;
        }
        return containsIgnoreCase(series.getTitle(), needle)
                || containsIgnoreCase(series.getSortTitle(), needle)
                || containsIgnoreCase(series.getLocalizedTitle(), needle);
    }

    private static boolean containsIgnoreCase(String value, String needle) {
        return value != null && value.toLowerCase(Locale.ROOT).contains(needle);
    }

    private static int clampPageSize(int size) {
        if (size <= 0) {
            return DEFAULT_PAGE_SIZE;
        }
        return Math.min(size, MAX_PAGE_SIZE);
    }

    private static Integer mapAgeRating(String ageRating) {
        if (ageRating == null) {
            return null;
        }
        return switch (ageRating.trim().toUpperCase(Locale.ROOT)) {
            case "EVERYONE" -> 0;
            case "TEEN" -> 12;
            case "MATURE" -> 15;
            case "ADULT" -> 18;
            default -> null;
        };
    }

    private static String formatSize(long bytes) {
        if (bytes < 1024) {
            return bytes + " B";
        }
        double kb = bytes / 1024.0;
        if (kb < 1024) {
            return String.format(Locale.ROOT, "%.1f KB", kb);
        }
        double mb = kb / 1024.0;
        return String.format(Locale.ROOT, "%.1f MB", mb);
    }

    private static MediaType resolveImageMediaType(String filename) {
        String lower = filename != null ? filename.toLowerCase(Locale.ROOT) : "";
        if (lower.endsWith(".webp")) return MediaType.parseMediaType("image/webp");
        if (lower.endsWith(".png")) return MediaType.IMAGE_PNG;
        if (lower.endsWith(".gif")) return MediaType.IMAGE_GIF;
        if (lower.endsWith(".avif")) return MediaType.parseMediaType("image/avif");
        if (lower.endsWith(".bmp")) return MediaType.parseMediaType("image/bmp");
        return MediaType.IMAGE_JPEG;
    }

    private static ResponseStatusException unauthorized() {
        return new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid API key");
    }

    private record PageImage(ChapterPageEntity page, byte[] bytes) {}

    public record UserMeDto(String id, String email, List<String> roles, boolean sharedAllLibraries) {}

    public record PageResponse<T>(
            List<T> content,
            long totalElements,
            int totalPages,
            int number,
            int size,
            int numberOfElements,
            boolean first,
            boolean last,
            boolean empty
    ) {
        static <T> PageResponse<T> of(List<T> content, long totalElements, int number, int size) {
            int totalPages = totalElements == 0 ? 0 : (int) ((totalElements + size - 1) / size);
            boolean first = number <= 0;
            boolean last = totalPages == 0 || number >= totalPages - 1;
            return new PageResponse<>(
                    content,
                    totalElements,
                    totalPages,
                    number,
                    size,
                    content.size(),
                    first,
                    last,
                    content.isEmpty()
            );
        }
    }

    public record SeriesDto(
            String id,
            String libraryId,
            String name,
            String url,
            String created,
            String lastModified,
            int booksCount,
            int booksReadCount,
            int booksUnreadCount,
            int booksInProgressCount,
            SeriesMetadataDto metadata
    ) {}

    public record SeriesMetadataDto(
            String status,
            String title,
            String titleSort,
            String summary,
            String publisher,
            Integer ageRating,
            List<String> genres,
            List<String> tags
    ) {}

    public record BookDto(
            String id,
            String seriesId,
            String seriesTitle,
            String libraryId,
            String name,
            String url,
            double number,
            String created,
            String lastModified,
            long sizeBytes,
            String size,
            BookMediaDto media,
            BookMetadataDto metadata,
            ReadProgressDto readProgress
    ) {}

    public record BookMediaDto(String status, String mediaType, int pagesCount) {}

    public record BookMetadataDto(String title, String number, double numberSort) {}

    public record ReadProgressDto(
            int page,
            boolean completed,
            String readDate,
            String created,
            String lastModified
    ) {}

    public record PageDto(int number, String fileName, String mediaType, int width, int height) {}

    public record ReadProgressPatchRequest(Integer page, Boolean completed) {}
}
