package com.fnthero.manhwacloud.api;

import com.fnthero.manhwacloud.config.AppProperties;
import com.fnthero.manhwacloud.domain.ChapterEntity;
import com.fnthero.manhwacloud.domain.ChapterRepository;
import com.fnthero.manhwacloud.domain.LibraryEntity;
import com.fnthero.manhwacloud.domain.LibraryRepository;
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
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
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
@RequestMapping("/opds/{key}")
public class OpdsController {

    private static final String NAVIGATION = "application/atom+xml;profile=opds-catalog;kind=navigation";
    private static final String ACQUISITION = "application/atom+xml;profile=opds-catalog;kind=acquisition";
    private static final String FREE = "http://opds-spec.org/acquisition/open-access";
    private static final String IMAGE = "http://opds-spec.org/image";
    private static final int PAGE_SIZE = 100;

    private final LibraryRepository libraries;
    private final SeriesRepository series;
    private final ChapterRepository chapters;
    private final UserRepository users;
    private final ContentAccessService access;
    private final UserPermissionService permissions;
    private final AppProperties properties;
    private final ChapterDownloadController downloads;

    public OpdsController(LibraryRepository libraries, SeriesRepository series, ChapterRepository chapters,
            UserRepository users, ContentAccessService access, UserPermissionService permissions,
            AppProperties properties, ChapterDownloadController downloads) {
        this.libraries = libraries;
        this.series = series;
        this.chapters = chapters;
        this.users = users;
        this.access = access;
        this.permissions = permissions;
        this.properties = properties;
        this.downloads = downloads;
    }

    @GetMapping({"", "/"})
    public ResponseEntity<String> catalog(@PathVariable String key, @RequestParam(defaultValue = "0") int page) {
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
    public ResponseEntity<String> library(@PathVariable String key, @PathVariable long id,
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
    public ResponseEntity<String> series(@PathVariable String key, @PathVariable long id,
            @RequestParam(defaultValue = "0") int page) {
        SeriesEntity item = accessibleSeries(context(key), id);
        String root = root(key);
        List<String> entries = chapters.findBySeriesIdOrderByChapterNumberAsc(id).stream()
                .map(chapter -> entry("chapter", chapter.getId(), chapter.getTitle(),
                        link(FREE, root + "/chapters/" + chapter.getId() + "/download",
                                ChapterDownloadController.mediaType(chapter))
                                + image(chapter.getCoverPath(), root + "/chapters/" + chapter.getId() + "/cover")))
                .toList();
        return feed("series:" + id, item.getTitle(), root + "/series/" + id, root, ACQUISITION, entries, page);
    }

    @GetMapping("/chapters/{id}/download")
    public void download(@PathVariable String key, @PathVariable long id, HttpServletResponse response) throws IOException {
        UserEntity user = resolveUser(key);
        permissions.requirePermission(user, UserPermission.OPDS_ACCESS);
        permissions.requirePermission(user, UserPermission.FILE_DOWNLOAD);
        accessibleChapter(accessContext(user), id);
        downloads.write(id, response);
    }

    @GetMapping("/series/{id}/cover")
    public ResponseEntity<FileSystemResource> seriesCover(@PathVariable String key, @PathVariable long id) throws IOException {
        return cover(accessibleSeries(context(key), id).getCoverPath());
    }

    @GetMapping("/chapters/{id}/cover")
    public ResponseEntity<FileSystemResource> chapterCover(@PathVariable String key, @PathVariable long id) throws IOException {
        return cover(accessibleChapter(context(key), id).getCoverPath());
    }

    private AccessContext context(String key) {
        UserEntity user = resolveUser(key);
        permissions.requirePermission(user, UserPermission.OPDS_ACCESS);
        return accessContext(user);
    }

    private UserEntity resolveUser(String key) {
        if (!key.matches("[A-Za-z0-9_-]{32}")) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid catalog key");
        }
        return users.findByApiKeyHash(AuthController.sha256Hex(key))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid catalog key"));
    }

    private AccessContext accessContext(UserEntity user) {
        return access.resolveContext(new AuthenticatedUser(
                user.getId(), user.getUsername(), user.getRole(), user.getMaxAgeRating()));
    }

    private SeriesEntity accessibleSeries(AccessContext context, long id) {
        return series.findById(id).filter(context::canAccessSeries).orElseThrow(OpdsController::notFound);
    }

    private ChapterEntity accessibleChapter(AccessContext context, long id) {
        ChapterEntity chapter = chapters.findById(id)
                .filter(item -> context.canAccessLibrary(item.getLibraryId())).orElseThrow(OpdsController::notFound);
        accessibleSeries(context, chapter.getSeriesId());
        return chapter;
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
                + "<feed xmlns=\"http://www.w3.org/2005/Atom\"><id>urn:mungge:opds:" + id + "</id>"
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

    private static String coverType(String path) {
        if (path == null) return null;
        String lower = path.toLowerCase(java.util.Locale.ROOT);
        if (lower.endsWith(".webp")) return "image/webp";
        if (lower.endsWith(".png")) return "image/png";
        if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) return "image/jpeg";
        if (lower.endsWith(".gif")) return "image/gif";
        if (lower.endsWith(".avif")) return "image/avif";
        return null;
    }

    private static String link(String rel, String url, String type) {
        return "<link rel=\"" + rel + "\" href=\"" + escape(url) + "\" type=\"" + escape(type) + "\"/>";
    }

    private static String escape(String value) {
        return value.replaceAll("[\\x00-\\x08\\x0B\\x0C\\x0E-\\x1F\\uFFFE\\uFFFF]", "")
                .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }

    private static String root(String key) {
        return "/opds/" + key;
    }

    private static ResponseStatusException notFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Catalog item not found");
    }
}
