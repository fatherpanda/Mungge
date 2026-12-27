package com.fnthero.manhwacloud.api;

import com.fnthero.manhwacloud.domain.ChapterEntity;
import com.fnthero.manhwacloud.domain.ChapterRepository;
import com.fnthero.manhwacloud.domain.LibraryEntity;
import com.fnthero.manhwacloud.domain.LibraryRepository;
import com.fnthero.manhwacloud.domain.ReadingProgressEntity;
import com.fnthero.manhwacloud.domain.ReadingProgressRepository;
import com.fnthero.manhwacloud.domain.SeriesEntity;
import com.fnthero.manhwacloud.domain.SeriesRepository;
import com.fnthero.manhwacloud.domain.UserEntity;
import com.fnthero.manhwacloud.domain.UserPermission;
import com.fnthero.manhwacloud.security.ContentAccessService.AccessContext;
import com.fnthero.manhwacloud.security.UserPermissionService;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * OPDS 2.0 JSON catalog endpoints ({@code application/opds+json}).
 *
 * <p>Reuses user API-key authentication, {@link UserPermission#OPDS_ACCESS} checks,
 * and {@link AccessContext} library/age-rating filtering from {@link OpdsController}.
 */
@RestController
@RequestMapping(value = {"/opds/v2", "/opds/v2/{key}"}, produces = OpdsV2Controller.OPDS_JSON)
public class OpdsV2Controller {

    public static final String OPDS_JSON = "application/opds+json";
    private static final MediaType OPDS_JSON_MEDIA_TYPE = MediaType.parseMediaType(OPDS_JSON);
    private static final int PAGE_SIZE = 100;

    private final LibraryRepository libraries;
    private final SeriesRepository series;
    private final ChapterRepository chapters;
    private final ReadingProgressRepository readingProgress;
    private final UserPermissionService permissions;
    private final OpdsController opds;

    public OpdsV2Controller(
            LibraryRepository libraries,
            SeriesRepository series,
            ChapterRepository chapters,
            ReadingProgressRepository readingProgress,
            UserPermissionService permissions,
            OpdsController opds
    ) {
        this.libraries = libraries;
        this.series = series;
        this.chapters = chapters;
        this.readingProgress = readingProgress;
        this.permissions = permissions;
        this.opds = opds;
    }

    @GetMapping({"", "/"})
    public ResponseEntity<Map<String, Object>> root(@PathVariable(required = false) String key) {
        AccessContext context = authorizedContext(key);
        String v2Root = v2Root(key);

        List<Map<String, Object>> navigation = new ArrayList<>();
        navigation.add(navLink("All Series", v2Root + "/all", OPDS_JSON, null));
        navigation.add(navLink("Recently Updated", v2Root + "/recent", OPDS_JSON, null));
        libraries.findAll().stream()
                .filter(library -> context.canAccessLibrary(library.getId()))
                .sorted(Comparator.comparing(LibraryEntity::getName).thenComparing(LibraryEntity::getId))
                .forEach(library -> navigation.add(navLink(
                        library.getName(),
                        v2Root + "/libraries/" + library.getId(),
                        OPDS_JSON,
                        null
                )));

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("metadata", metadata("Mungge", navigation.size()));
        body.put("links", List.of(
                link("self", v2Root, OPDS_JSON),
                link("start", v2Root, OPDS_JSON)
        ));
        body.put("navigation", navigation);
        return ok(body);
    }

    @GetMapping("/all")
    public ResponseEntity<Map<String, Object>> allSeries(
            @PathVariable(required = false) String key,
            @RequestParam(defaultValue = "0") int page
    ) {
        AccessContext context = authorizedContext(key);
        List<SeriesEntity> items = series.findAll().stream()
                .filter(context::canAccessSeries)
                .sorted(Comparator.comparing(SeriesEntity::getSortTitle, Comparator.nullsLast(String::compareToIgnoreCase))
                        .thenComparing(SeriesEntity::getId))
                .toList();
        return seriesPublicationFeed(key, "All Series", v2Root(key) + "/all", items, page);
    }

    @GetMapping("/recent")
    public ResponseEntity<Map<String, Object>> recentSeries(
            @PathVariable(required = false) String key,
            @RequestParam(defaultValue = "0") int page
    ) {
        AccessContext context = authorizedContext(key);
        List<SeriesEntity> items = series.findAll().stream()
                .filter(context::canAccessSeries)
                .sorted(Comparator.comparing(SeriesEntity::getUpdatedAt, Comparator.nullsLast(Comparator.reverseOrder()))
                        .thenComparing(SeriesEntity::getId, Comparator.reverseOrder()))
                .toList();
        return seriesPublicationFeed(key, "Recently Updated", v2Root(key) + "/recent", items, page);
    }

    @GetMapping("/libraries/{libraryId}")
    public ResponseEntity<Map<String, Object>> library(
            @PathVariable(required = false) String key,
            @PathVariable long libraryId,
            @RequestParam(defaultValue = "0") int page
    ) {
        AccessContext context = authorizedContext(key);
        LibraryEntity library = libraries.findById(libraryId)
                .filter(item -> context.canAccessLibrary(item.getId()))
                .orElseThrow(OpdsController::notFound);

        List<SeriesEntity> items = series.findByLibraryIdOrderBySortTitleAsc(libraryId).stream()
                .filter(context::canAccessSeries)
                .toList();
        return seriesPublicationFeed(key, library.getName(), v2Root(key) + "/libraries/" + libraryId, items, page);
    }

    @GetMapping("/series/{seriesId}")
    public ResponseEntity<Map<String, Object>> series(
            @PathVariable(required = false) String key,
            @PathVariable long seriesId,
            @RequestParam(defaultValue = "0") int page
    ) {
        UserEntity user = opds.resolveUser(key);
        permissions.requirePermission(user, UserPermission.OPDS_ACCESS);
        SeriesEntity item = opds.accessibleSeries(opds.accessContext(user), seriesId);

        List<ChapterEntity> seriesChapters = chapters.findBySeriesIdOrderByChapterNumberAsc(seriesId);
        int[] slice = sliceBounds(seriesChapters.size(), page);
        List<ChapterEntity> pageChapters = seriesChapters.subList(slice[0], slice[1]);
        Map<Long, ReadingProgressEntity> progressByChapter = loadProgressMap(user.getId(), pageChapters);

        String v1Root = OpdsController.root(key);
        String v2Root = v2Root(key);
        String selfPath = v2Root + "/series/" + seriesId;

        List<Map<String, Object>> publications = pageChapters.stream()
                .map(chapter -> chapterPublication(v1Root, chapter, progressByChapter.get(chapter.getId())))
                .toList();

        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("title", item.getTitle());
        meta.put("identifier", "urn:mungge:series:" + item.getId());
        meta.put("numberOfItems", seriesChapters.size());
        meta.put("itemsPerPage", PAGE_SIZE);
        meta.put("currentPage", page + 1);
        if (item.getAuthor() != null && !item.getAuthor().isBlank()) {
            meta.put("author", item.getAuthor());
        }
        if (item.getArtist() != null && !item.getArtist().isBlank()) {
            meta.put("artist", item.getArtist());
        }
        if (item.getPublisher() != null && !item.getPublisher().isBlank()) {
            meta.put("publisher", item.getPublisher());
        }
        if (item.getSummary() != null && !item.getSummary().isBlank()) {
            meta.put("description", item.getSummary());
        }
        if (item.getUpdatedAt() != null && !item.getUpdatedAt().isBlank()) {
            meta.put("modified", item.getUpdatedAt());
        }

        List<Map<String, Object>> links = paginationLinks(selfPath, v2Root, page, slice[1], seriesChapters.size());
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("metadata", meta);
        body.put("links", links);
        body.put("publications", publications);
        return ok(body);
    }

    private ResponseEntity<Map<String, Object>> seriesPublicationFeed(
            String key,
            String title,
            String selfPath,
            List<SeriesEntity> items,
            int page
    ) {
        int[] slice = sliceBounds(items.size(), page);
        String v1Root = OpdsController.root(key);
        String v2Root = v2Root(key);

        List<Map<String, Object>> publications = items.subList(slice[0], slice[1]).stream()
                .map(item -> seriesPublication(v1Root, v2Root, item))
                .toList();

        Map<String, Object> meta = metadata(title, items.size());
        meta.put("itemsPerPage", PAGE_SIZE);
        meta.put("currentPage", page + 1);

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("metadata", meta);
        body.put("links", paginationLinks(selfPath, v2Root, page, slice[1], items.size()));
        body.put("navigation", List.of(
                navLink("Root", v2Root, OPDS_JSON, "start")
        ));
        body.put("publications", publications);
        return ok(body);
    }

    private Map<String, Object> seriesPublication(String v1Root, String v2Root, SeriesEntity item) {
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("@type", "http://schema.org/ComicSeries");
        meta.put("title", item.getTitle());
        meta.put("identifier", "urn:mungge:series:" + item.getId());
        if (item.getAuthor() != null && !item.getAuthor().isBlank()) {
            meta.put("author", item.getAuthor());
        }
        if (item.getUpdatedAt() != null && !item.getUpdatedAt().isBlank()) {
            meta.put("modified", item.getUpdatedAt());
        }

        Map<String, Object> pub = new LinkedHashMap<>();
        pub.put("metadata", meta);
        pub.put("links", List.of(
                link("subsection", v2Root + "/series/" + item.getId(), OPDS_JSON)
        ));
        String coverType = OpdsController.coverType(item.getCoverPath());
        if (coverType != null) {
            pub.put("images", List.of(link(OpdsController.IMAGE, v1Root + "/series/" + item.getId() + "/cover", coverType)));
        }
        return pub;
    }

    private Map<String, Object> chapterPublication(String v1Root, ChapterEntity chapter, ReadingProgressEntity progress) {
        int totalPages = Math.max(0, chapter.getTotalPages());

        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("@type", "http://schema.org/ComicIssue");
        meta.put("title", chapter.getTitle());
        meta.put("identifier", "urn:mungge:chapter:" + chapter.getId());
        meta.put("numberOfPages", totalPages);
        if (chapter.getUpdatedAt() != null && !chapter.getUpdatedAt().isBlank()) {
            meta.put("modified", chapter.getUpdatedAt());
        }

        Map<String, Object> downloadLink = link(
                OpdsController.FREE,
                v1Root + "/chapters/" + chapter.getId() + "/download",
                ChapterDownloadController.mediaType(chapter)
        );

        // OPDS-PSE 1.2 streaming link template (1-based pageNumber matching chapter_pages.page_number).
        Map<String, Object> streamLink = new LinkedHashMap<>();
        streamLink.put("rel", OpdsController.PSE_STREAM);
        streamLink.put("href", v1Root + "/chapters/" + chapter.getId() + "/pages/{pageNumber}");
        streamLink.put("type", "image/jpeg");
        streamLink.put("templated", true);
        Map<String, Object> pseProps = new LinkedHashMap<>();
        pseProps.put("numberOfPages", totalPages);
        if (progress != null) {
            int rawLastRead = Math.max(0, progress.getCurrentPage());
            int lastRead = totalPages > 0 ? Math.min(rawLastRead, totalPages) : rawLastRead;
            if (lastRead > 0) {
                pseProps.put("lastRead", lastRead);
            }
            if (progress.getLastReadAt() != null && !progress.getLastReadAt().isBlank()) {
                pseProps.put("lastReadDate", progress.getLastReadAt());
            }
        }
        streamLink.put("properties", pseProps);

        Map<String, Object> pub = new LinkedHashMap<>();
        pub.put("metadata", meta);
        pub.put("links", List.of(downloadLink, streamLink));
        String coverType = OpdsController.coverType(chapter.getCoverPath());
        if (coverType != null) {
            pub.put("images", List.of(link(OpdsController.IMAGE, v1Root + "/chapters/" + chapter.getId() + "/cover", coverType)));
        }
        return pub;
    }

    private AccessContext authorizedContext(String key) {
        UserEntity user = opds.resolveUser(key);
        permissions.requirePermission(user, UserPermission.OPDS_ACCESS);
        return opds.accessContext(user);
    }

    private Map<Long, ReadingProgressEntity> loadProgressMap(long userId, List<ChapterEntity> pageChapters) {
        if (pageChapters.isEmpty()) {
            return Map.of();
        }
        List<Long> ids = pageChapters.stream().map(ChapterEntity::getId).toList();
        Map<Long, ReadingProgressEntity> result = new HashMap<>();
        for (ReadingProgressEntity progress : readingProgress.findByIdUserIdAndIdChapterIdIn(userId, ids)) {
            result.put(progress.getId().getChapterId(), progress);
        }
        return result;
    }

    private static int[] sliceBounds(int size, int page) {
        if (page < 0 || (long) page * PAGE_SIZE > size) {
            throw OpdsController.notFound();
        }
        int start = page * PAGE_SIZE;
        int end = Math.min(start + PAGE_SIZE, size);
        return new int[] {start, end};
    }

    private static List<Map<String, Object>> paginationLinks(String selfPath, String root, int page, int end, int total) {
        List<Map<String, Object>> links = new ArrayList<>();
        links.add(link("self", selfPath + "?page=" + page, OPDS_JSON));
        links.add(link("start", root, OPDS_JSON));
        if (page > 0) {
            links.add(link("previous", selfPath + "?page=" + (page - 1), OPDS_JSON));
        }
        if (end < total) {
            links.add(link("next", selfPath + "?page=" + (page + 1), OPDS_JSON));
        }
        return links;
    }

    private static Map<String, Object> metadata(String title, int numberOfItems) {
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("title", title);
        meta.put("numberOfItems", numberOfItems);
        return meta;
    }

    private static Map<String, Object> link(String rel, String href, String type) {
        Map<String, Object> link = new LinkedHashMap<>();
        link.put("rel", rel);
        link.put("href", href);
        link.put("type", type);
        return link;
    }

    private static Map<String, Object> navLink(String title, String href, String type, String rel) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("title", title);
        item.put("href", href);
        item.put("type", type);
        if (rel != null) {
            item.put("rel", rel);
        }
        return item;
    }

    private static String v2Root(String key) {
        return key == null ? "/opds/v2" : "/opds/v2/" + key;
    }

    private static ResponseEntity<Map<String, Object>> ok(Map<String, Object> body) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .contentType(OPDS_JSON_MEDIA_TYPE)
                .body(body);
    }
}
