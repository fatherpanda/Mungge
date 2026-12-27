package com.fnthero.manhwacloud.api;

import com.fnthero.manhwacloud.archive.ArchiveReaderFactory;
import com.fnthero.manhwacloud.cache.ChapterCacheResolver;
import com.fnthero.manhwacloud.config.AppProperties;
import com.fnthero.manhwacloud.domain.ChapterEntity;
import com.fnthero.manhwacloud.domain.ChapterPageEntity;
import com.fnthero.manhwacloud.domain.ChapterPageRepository;
import com.fnthero.manhwacloud.domain.ChapterRepository;
import com.fnthero.manhwacloud.domain.LibraryEntity;
import com.fnthero.manhwacloud.domain.LibraryRepository;
import com.fnthero.manhwacloud.domain.ReadingProgressEntity;
import com.fnthero.manhwacloud.domain.ReadingProgressRepository;
import com.fnthero.manhwacloud.domain.SeriesEntity;
import com.fnthero.manhwacloud.domain.SeriesRepository;
import com.fnthero.manhwacloud.domain.UserEntity;
import com.fnthero.manhwacloud.domain.UserPermission;
import com.fnthero.manhwacloud.domain.UserRepository;
import com.fnthero.manhwacloud.security.AuthenticatedUser;
import com.fnthero.manhwacloud.security.ContentAccessService;
import com.fnthero.manhwacloud.security.ContentAccessService.AccessContext;
import com.fnthero.manhwacloud.security.UserPermissionService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.core.io.FileSystemResource;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping({"/opds", "/opds/{key}"})
public class OpdsController {

    private static final String NAVIGATION = "application/atom+xml;profile=opds-catalog;kind=navigation";
    private static final String ACQUISITION = "application/atom+xml;profile=opds-catalog;kind=acquisition";
    static final String FREE = "http://opds-spec.org/acquisition/open-access";
    static final String IMAGE = "http://opds-spec.org/image";
    static final String PSE_STREAM = "http://vaemendis.net/opds-pse/stream";
    static final String PSE_NS = "http://vaemendis.net/opds-pse/ns";
    private static final int PAGE_SIZE = 100;

    private final LibraryRepository libraries;
    private final SeriesRepository series;
    private final ChapterRepository chapters;
    private final ChapterPageRepository chapterPages;
    private final ReadingProgressRepository readingProgress;
    private final HttpServletRequest request;
    private final HttpServletResponse response;
    private final UserRepository users;
    private final ContentAccessService access;
    private final UserPermissionService permissions;
    private final AppProperties properties;
    private final ChapterDownloadController downloads;
    private final ChapterCacheResolver cacheResolver;
    private final ArchiveReaderFactory archiveReaderFactory;

    public OpdsController(LibraryRepository libraries, SeriesRepository series, ChapterRepository chapters,
            ChapterPageRepository chapterPages, ReadingProgressRepository readingProgress,
            HttpServletRequest request, HttpServletResponse response, UserRepository users,
            ContentAccessService access, UserPermissionService permissions,
            AppProperties properties, ChapterDownloadController downloads,
            ChapterCacheResolver cacheResolver, ArchiveReaderFactory archiveReaderFactory) {
        this.libraries = libraries;
        this.series = series;
        this.chapters = chapters;
        this.chapterPages = chapterPages;
        this.readingProgress = readingProgress;
        this.request = request;
        this.response = response;
        this.users = users;
        this.access = access;
        this.permissions = permissions;
        this.properties = properties;
        this.downloads = downloads;
        this.cacheResolver = cacheResolver;
        this.archiveReaderFactory = archiveReaderFactory;
    }

    @GetMapping({"", "/"})
    public ResponseEntity<String> catalog(@PathVariable(required = false) String key, @RequestParam(defaultValue = "0") int page) {
        AccessContext context = context(key);
        String path = root(key);
        List<String> entries = libraries.findAll().stream()
                .filter(library -> context.canAccessLibrary(library.getId()))
                .sorted(Comparator.comparing(LibraryEntity::getName).thenComparing(LibraryEntity::getId))
                .map(library -> entry("library", library.getId(), library.getName(),
                        link("subsection", path + "/libraries/" + library.getId(), NAVIGATION)))
                .toList();
        return feed("root", "Mungge", path, path, NAVIGATION, entries, page);
    }

    @GetMapping("/libraries/{id}")
    public ResponseEntity<String> library(@PathVariable(required = false) String key, @PathVariable long id,
            @RequestParam(defaultValue = "0") int page) {
        AccessContext context = context(key);
        LibraryEntity library = libraries.findById(id).filter(item -> context.canAccessLibrary(item.getId()))
                .orElseThrow(OpdsController::notFound);
        String root = root(key);
        List<String> entries = series.findByLibraryIdOrderBySortTitleAsc(id).stream()
                .filter(context::canAccessSeries)
                .map(item -> entry("series", item.getId(), item.getTitle(),
                        link("subsection", root + "/series/" + item.getId(), ACQUISITION)
                                + image(item.getCoverPath(), root + "/series/" + item.getId() + "/cover")))
                .toList();
        return feed("library:" + id, library.getName(), root + "/libraries/" + id, root, NAVIGATION, entries, page);
    }

    @GetMapping("/series/{id}")
    public ResponseEntity<String> series(@PathVariable(required = false) String key, @PathVariable long id,
            @RequestParam(defaultValue = "0") int page) {
        UserEntity user = resolveUser(key);
        permissions.requirePermission(user, UserPermission.OPDS_ACCESS);
        SeriesEntity item = accessibleSeries(accessContext(user), id);
        String root = root(key);
        List<ChapterEntity> seriesChapters = chapters.findBySeriesIdOrderByChapterNumberAsc(id);
        Map<Long, ReadingProgressEntity> progressByChapter = loadProgressMap(user.getId(), seriesChapters);
        List<String> entries = seriesChapters.stream()
                .map(chapter -> entry("chapter", chapter.getId(), chapter.getTitle(),
                        link(FREE, root + "/chapters/" + chapter.getId() + "/download",
                                ChapterDownloadController.mediaType(chapter))
                                + pseStreamLink(root, chapter, progressByChapter.get(chapter.getId()))
                                + image(chapter.getCoverPath(), root + "/chapters/" + chapter.getId() + "/cover")))
                .toList();
        return feed("series:" + id, item.getTitle(), root + "/series/" + id, root, ACQUISITION, entries, page);
    }

    /**
     * OPDS-PSE 1.2 page streaming endpoint.
     *
     * <p>Note on indexing: The OPDS-PSE 1.0/1.2 spec defines {@code {pageNumber}} templates as
     * 0-based in some legacy clients, whereas this server stores {@code chapter_pages.page_number}
     * and {@code reading_progress.current_page} as 1-based integers. This endpoint uses 1-based
     * {@code pageNum} directly matching {@code chapter_pages.page_number} and rejects values
     * {@code <= 0} with {@code 404}.
     */
    @GetMapping("/chapters/{id}/pages/{pageNum}")
    public ResponseEntity<byte[]> streamPage(@PathVariable(required = false) String key, @PathVariable long id,
            @PathVariable int pageNum) {
        UserEntity user = resolveUser(key);
        permissions.requirePermission(user, UserPermission.OPDS_ACCESS);
        permissions.requirePermission(user, UserPermission.PAGE_STREAMING);
        AccessContext ctx = accessContext(user);
        accessibleChapter(ctx, id);
        if (pageNum <= 0) {
            throw notFound();
        }
        try {
            PagePayload payload = cacheResolver.withCachedChapter(id, archive -> {
                ChapterPageEntity page = chapterPages.findByChapterIdAndPageNumber(id, pageNum)
                        .orElseThrow(OpdsController::notFound);
                ByteArrayOutputStream output = new ByteArrayOutputStream();
                archiveReaderFactory.getReader(archive).extractEntry(archive, page.getEntryName(), output);
                return new PagePayload(page.getEntryName(), output.toByteArray());
            });
            return ResponseEntity.ok()
                    .cacheControl(CacheControl.noStore())
                    .contentType(MediaType.parseMediaType(resolveImageMediaType(payload.entryName())))
                    .contentLength(payload.bytes().length)
                    .body(payload.bytes());
        } catch (IOException e) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Failed to stream page image", e);
        }
    }

    private record PagePayload(String entryName, byte[] bytes) {}

    @GetMapping("/chapters/{id}/download")
    public void download(@PathVariable(required = false) String key, @PathVariable long id, HttpServletResponse response) throws IOException {
        UserEntity user = resolveUser(key);
        permissions.requirePermission(user, UserPermission.OPDS_ACCESS);
        permissions.requirePermission(user, UserPermission.FILE_DOWNLOAD);
        accessibleChapter(accessContext(user), id);
        downloads.write(id, response);
    }

    @GetMapping("/series/{id}/cover")
    public ResponseEntity<FileSystemResource> seriesCover(@PathVariable(required = false) String key, @PathVariable long id) throws IOException {
        return cover(accessibleSeries(context(key), id).getCoverPath());
    }

    @GetMapping("/chapters/{id}/cover")
    public ResponseEntity<FileSystemResource> chapterCover(@PathVariable(required = false) String key, @PathVariable long id) throws IOException {
        return cover(accessibleChapter(context(key), id).getCoverPath());
    }

    private AccessContext context(String key) {
        UserEntity user = resolveUser(key);
        permissions.requirePermission(user, UserPermission.OPDS_ACCESS);
        return accessContext(user);
    }

    UserEntity resolveUser(String key) {
        if (key == null) {
            try {
                return ReaderKeyHeaders.resolve(request.getHeader("X-API-Key"), request.getHeader("Authorization"),
                        users::findByApiKeyHash);
            } catch (ResponseStatusException ex) {
                response.setHeader("WWW-Authenticate", "Basic realm=\"Mungge OPDS\"");
                throw ex;
            }
        }
        UserEntity user = ReaderKeyHeaders.lookup(key, users::findByApiKeyHash)
                .orElseThrow(ReaderKeyHeaders::unauthorized);
        // Limit writes while a client is streaming pages. Rotation clears the usage marker.
        String minute = Instant.now().truncatedTo(ChronoUnit.MINUTES).toString();
        if (!minute.equals(user.getOpdsUrlLastUsed())) {
            users.recordUrlAccess(user.getId(), user.getApiKeyHash(), minute);
        }
        return user;
    }

    AccessContext accessContext(UserEntity user) {
        return access.resolveContext(new AuthenticatedUser(
                user.getId(), user.getUsername(), user.getRole(), user.getMaxAgeRating()));
    }

    SeriesEntity accessibleSeries(AccessContext context, long id) {
        return series.findById(id).filter(context::canAccessSeries).orElseThrow(OpdsController::notFound);
    }

    ChapterEntity accessibleChapter(AccessContext context, long id) {
        ChapterEntity chapter = chapters.findById(id)
                .filter(item -> context.canAccessLibrary(item.getLibraryId())).orElseThrow(OpdsController::notFound);
        accessibleSeries(context, chapter.getSeriesId());
        return chapter;
    }

    private Map<Long, ReadingProgressEntity> loadProgressMap(long userId, List<ChapterEntity> seriesChapters) {
        if (seriesChapters.isEmpty()) {
            return Map.of();
        }
        List<Long> ids = seriesChapters.stream().map(ChapterEntity::getId).toList();
        Map<Long, ReadingProgressEntity> result = new HashMap<>();
        for (ReadingProgressEntity progress : readingProgress.findByIdUserIdAndIdChapterIdIn(userId, ids)) {
            result.put(progress.getId().getChapterId(), progress);
        }
        return result;
    }

    /**
     * Builds the OPDS-PSE 1.2 streaming link element.
     *
     * <p>{@code pse:count} is the total number of pages in the chapter.
     * {@code pse:lastRead} is 1-based matching {@code reading_progress.current_page}
     * (clamped safely to {@code [0, totalPages]} when {@code totalPages > 0}).
     */
    private static String pseStreamLink(String root, ChapterEntity chapter, ReadingProgressEntity progress) {
        int totalPages = Math.max(0, chapter.getTotalPages());
        StringBuilder sb = new StringBuilder();
        sb.append("<link rel=\"").append(PSE_STREAM)
                .append("\" href=\"").append(escape(root + "/chapters/" + chapter.getId() + "/pages/{pageNumber}"))
                .append("\" type=\"image/jpeg\"")
                .append(" pse:count=\"").append(totalPages).append("\"");
        if (progress != null) {
            int rawLastRead = Math.max(0, progress.getCurrentPage());
            int lastRead = totalPages > 0 ? Math.min(rawLastRead, totalPages) : rawLastRead;
            if (lastRead > 0) {
                sb.append(" pse:lastRead=\"").append(lastRead).append("\"");
            }
            if (progress.getLastReadAt() != null && !progress.getLastReadAt().isBlank()) {
                sb.append(" pse:lastReadDate=\"").append(escape(progress.getLastReadAt())).append("\"");
            }
        }
        sb.append("/>");
        return sb.toString();
    }

    private ResponseEntity<FileSystemResource> cover(String relativePath) throws IOException {
        if (relativePath == null || relativePath.isBlank()) {
            throw notFound();
        }
        Path directory = properties.thumbnailsDir().toRealPath();
        Path candidate = directory.resolve(relativePath).normalize();
        if (!candidate.startsWith(directory) || !Files.isRegularFile(candidate)
                || !candidate.toRealPath().startsWith(directory)) {
            throw notFound();
        }
        String mediaType = coverType(relativePath);
        if (mediaType == null) {
            throw notFound();
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.parseMediaType(mediaType))
                .body(new FileSystemResource(candidate));
    }

    private static ResponseEntity<String> feed(String id, String title, String path, String root, String type,
            List<String> entries, int page) {
        if (page < 0 || (long) page * PAGE_SIZE > entries.size()) {
            throw notFound();
        }
        int start = page * PAGE_SIZE;
        int end = Math.min(start + PAGE_SIZE, entries.size());
        String xml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                + "<feed xmlns=\"http://www.w3.org/2005/Atom\" xmlns:pse=\"" + PSE_NS + "\"><id>urn:mungge:opds:" + id + "</id>"
                + "<title>" + escape(title) + "</title><updated>" + Instant.now() + "</updated>"
                + "<author><name>Mungge</name></author>" + link("self", path + "?page=" + page, type)
                + link("start", root, NAVIGATION)
                + (page > 0 ? link("previous", path + "?page=" + (page - 1), type) : "")
                + (end < entries.size() ? link("next", path + "?page=" + (page + 1), type) : "")
                + String.join("", entries.subList(start, end)) + "</feed>";
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .contentType(MediaType.parseMediaType(type + ";charset=UTF-8")).body(xml);
    }

    private static String entry(String kind, long id, String title, String links) {
        return "<entry><id>urn:mungge:" + kind + ":" + id + "</id><title>" + escape(title)
                + "</title><updated>" + Instant.now() + "</updated>" + links + "</entry>";
    }

    private static String image(String relativePath, String url) {
        String type = coverType(relativePath);
        return type == null ? "" : link(IMAGE, url, type);
    }

    static String coverType(String path) {
        if (path == null) return null;
        String lower = path.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".webp")) return "image/webp";
        if (lower.endsWith(".png")) return "image/png";
        if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) return "image/jpeg";
        if (lower.endsWith(".gif")) return "image/gif";
        if (lower.endsWith(".avif")) return "image/avif";
        return null;
    }

    static String resolveImageMediaType(String filename) {
        String lower = filename != null ? filename.toLowerCase(Locale.ROOT) : "";
        if (lower.endsWith(".webp")) return "image/webp";
        if (lower.endsWith(".png")) return "image/png";
        if (lower.endsWith(".gif")) return "image/gif";
        if (lower.endsWith(".avif")) return "image/avif";
        if (lower.endsWith(".bmp")) return "image/bmp";
        return "image/jpeg";
    }

    private static String link(String rel, String url, String type) {
        return "<link rel=\"" + rel + "\" href=\"" + escape(url) + "\" type=\"" + escape(type) + "\"/>";
    }

    private static String escape(String value) {
        return value.replaceAll("[\\x00-\\x08\\x0B\\x0C\\x0E-\\x1F\\uFFFE\\uFFFF]", "")
                .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }

    static String root(String key) {
        return key == null ? "/opds" : "/opds/" + key;
    }

    static ResponseStatusException notFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Catalog item not found");
    }
}
