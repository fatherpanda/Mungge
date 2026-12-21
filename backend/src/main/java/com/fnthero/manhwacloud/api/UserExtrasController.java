package com.fnthero.manhwacloud.api;

import com.fnthero.manhwacloud.domain.ChapterEntity;
import com.fnthero.manhwacloud.domain.ChapterRepository;
import com.fnthero.manhwacloud.domain.CollectionEntity;
import com.fnthero.manhwacloud.domain.CollectionRepository;
import com.fnthero.manhwacloud.domain.CollectionSeriesEntity;
import com.fnthero.manhwacloud.domain.CollectionSeriesId;
import com.fnthero.manhwacloud.domain.CollectionSeriesRepository;
import com.fnthero.manhwacloud.domain.PageBookmarkEntity;
import com.fnthero.manhwacloud.domain.PageBookmarkRepository;
import com.fnthero.manhwacloud.domain.SeriesEntity;
import com.fnthero.manhwacloud.domain.SeriesRepository;
import com.fnthero.manhwacloud.domain.UserPermission;
import com.fnthero.manhwacloud.domain.WantToReadEntity;
import com.fnthero.manhwacloud.domain.WantToReadId;
import com.fnthero.manhwacloud.domain.WantToReadRepository;
import com.fnthero.manhwacloud.security.AuthenticatedUser;
import com.fnthero.manhwacloud.security.ContentAccessService;
import com.fnthero.manhwacloud.security.UserPermissionService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
public class UserExtrasController {

    private final WantToReadRepository wantToReadRepository;
    private final PageBookmarkRepository bookmarkRepository;
    private final CollectionRepository collectionRepository;
    private final CollectionSeriesRepository collectionSeriesRepository;
    private final SeriesRepository seriesRepository;
    private final ChapterRepository chapterRepository;
    private final ContentAccessService contentAccessService;
    private final UserPermissionService userPermissionService;

    public UserExtrasController(
            WantToReadRepository wantToReadRepository,
            PageBookmarkRepository bookmarkRepository,
            CollectionRepository collectionRepository,
            CollectionSeriesRepository collectionSeriesRepository,
            SeriesRepository seriesRepository,
            ChapterRepository chapterRepository,
            ContentAccessService contentAccessService,
            UserPermissionService userPermissionService
    ) {
        this.wantToReadRepository = wantToReadRepository;
        this.bookmarkRepository = bookmarkRepository;
        this.collectionRepository = collectionRepository;
        this.collectionSeriesRepository = collectionSeriesRepository;
        this.seriesRepository = seriesRepository;
        this.chapterRepository = chapterRepository;
        this.contentAccessService = contentAccessService;
        this.userPermissionService = userPermissionService;
    }

    // -------------------------------------------------------------------------
    // Want To Read
    // -------------------------------------------------------------------------

    @GetMapping("/api/want-to-read")
    public List<ApiDtos.SeriesDto> listWantToRead(Authentication authentication) {
        long userId = requireUserId(authentication);
        ContentAccessService.AccessContext access = contentAccessService.resolveContext(authentication);
        List<WantToReadEntity> entries = wantToReadRepository.findByIdUserIdOrderByCreatedAtDesc(userId);
        if (entries.isEmpty()) {
            return List.of();
        }
        Set<Long> seriesIds = entries.stream()
                .map(w -> w.getId().getSeriesId())
                .collect(Collectors.toSet());
        Map<Long, SeriesEntity> seriesById = seriesRepository.findAllById(seriesIds).stream()
                .collect(Collectors.toMap(SeriesEntity::getId, Function.identity()));
        return entries.stream()
                .map(w -> seriesById.get(w.getId().getSeriesId()))
                .filter(Objects::nonNull)
                .filter(access::canAccessSeries)
                .map(ApiDtos.SeriesDto::from)
                .toList();
    }

    @GetMapping("/api/want-to-read/{seriesId}/status")
    public Map<String, Boolean> getWantToReadStatus(@PathVariable long seriesId, Authentication authentication) {
        long userId = requireUserId(authentication);
        seriesRepository.findById(seriesId)
                .ifPresent(series -> contentAccessService.assertCanAccessSeries(authentication, series));
        boolean exists = wantToReadRepository.existsById(new WantToReadId(userId, seriesId));
        return Map.of("wantToRead", exists);
    }

    @PostMapping("/api/want-to-read/{seriesId}")
    public Map<String, Boolean> addWantToRead(@PathVariable long seriesId, Authentication authentication) {
        long userId = requireUserId(authentication);
        contentAccessService.requireAccessibleSeries(authentication, seriesId);
        WantToReadId id = new WantToReadId(userId, seriesId);
        if (!wantToReadRepository.existsById(id)) {
            WantToReadEntity entity = new WantToReadEntity();
            entity.setId(id);
            wantToReadRepository.save(entity);
        }
        return Map.of("wantToRead", true);
    }

    @DeleteMapping("/api/want-to-read/{seriesId}")
    public Map<String, Boolean> removeWantToRead(@PathVariable long seriesId, Authentication authentication) {
        long userId = requireUserId(authentication);
        WantToReadId id = new WantToReadId(userId, seriesId);
        if (wantToReadRepository.existsById(id)) {
            wantToReadRepository.deleteById(id);
        }
        return Map.of("wantToRead", false);
    }

    // -------------------------------------------------------------------------
    // Page Bookmarks
    // -------------------------------------------------------------------------

    @GetMapping("/api/bookmarks")
    public List<BookmarkDto> listBookmarks(
            @RequestParam(required = false) Long chapterId,
            Authentication authentication
    ) {
        long userId = requireUserId(authentication);
        ContentAccessService.AccessContext access = contentAccessService.resolveContext(authentication);
        if (chapterId != null) {
            chapterRepository.findById(chapterId)
                    .ifPresent(chapter -> contentAccessService.assertCanAccessChapter(authentication, chapter));
        }
        List<PageBookmarkEntity> entities = chapterId != null
                ? bookmarkRepository.findByUserIdAndChapterIdOrderByPageNumberAsc(userId, chapterId)
                : bookmarkRepository.findByUserIdOrderByCreatedAtDesc(userId);
        if (entities.isEmpty()) {
            return List.of();
        }
        Set<Long> chapterIds = entities.stream()
                .map(PageBookmarkEntity::getChapterId)
                .collect(Collectors.toSet());
        Map<Long, ChapterEntity> chaptersById = chapterRepository.findAllById(chapterIds).stream()
                .collect(Collectors.toMap(ChapterEntity::getId, Function.identity()));
        Set<Long> seriesIds = chaptersById.values().stream()
                .map(ChapterEntity::getSeriesId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        Map<Long, SeriesEntity> seriesById = seriesIds.isEmpty()
                ? Map.of()
                : seriesRepository.findAllById(seriesIds).stream()
                        .collect(Collectors.toMap(SeriesEntity::getId, Function.identity()));
        return entities.stream()
                .filter(e -> canAccessBookmark(e, access, chaptersById, seriesById))
                .map(e -> toBookmarkDto(e, chaptersById, seriesById))
                .toList();
    }

    @PostMapping("/api/chapters/{chapterId}/bookmarks")
    @org.springframework.transaction.annotation.Transactional
    public BookmarkDto upsertBookmark(
            @PathVariable long chapterId,
            @Valid @RequestBody BookmarkRequest request,
            Authentication authentication
    ) {
        long userId = requireUserId(authentication);
        userPermissionService.requirePermission(authentication, UserPermission.BOOKMARK_EDIT);
        ChapterController.assertContentVersion(
                contentAccessService.requireAccessibleChapter(authentication, chapterId), request.contentVersion());
        PageBookmarkEntity entity = bookmarkRepository
                .findByUserIdAndChapterIdAndPageNumber(userId, chapterId, request.pageNumber())
                .orElseGet(PageBookmarkEntity::new);
        entity.setUserId(userId);
        entity.setChapterId(chapterId);
        entity.setPageNumber(request.pageNumber());
        entity.setLabel((request.label() != null && !request.label().isBlank()) ? request.label().trim() : null);
        return toBookmarkDto(bookmarkRepository.save(entity));
    }

    @DeleteMapping("/api/bookmarks/{bookmarkId}")
    public ResponseEntity<Void> deleteBookmark(@PathVariable long bookmarkId, Authentication authentication) {
        long userId = requireUserId(authentication);
        userPermissionService.requirePermission(authentication, UserPermission.BOOKMARK_EDIT);
        PageBookmarkEntity entity = bookmarkRepository.findById(bookmarkId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Bookmark not found: " + bookmarkId));
        if (entity.getUserId() != userId) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Not your bookmark");
        }
        bookmarkRepository.delete(entity);
        return ResponseEntity.noContent().build();
    }

    // -------------------------------------------------------------------------
    // Collections
    // -------------------------------------------------------------------------

    @GetMapping("/api/collections")
    public List<CollectionDto> listCollections(Authentication authentication) {
        long userId = requireUserId(authentication);
        ContentAccessService.AccessContext access = contentAccessService.resolveContext(authentication);
        List<CollectionEntity> collections = collectionRepository.findByUserIdOrderByIdAsc(userId);
        if (collections.isEmpty()) {
            return List.of();
        }
        List<Long> collectionIds = collections.stream().map(CollectionEntity::getId).toList();
        List<CollectionSeriesEntity> allLinks = collectionSeriesRepository
                .findByIdCollectionIdInOrderBySortOrderAsc(collectionIds);
        Map<Long, List<CollectionSeriesEntity>> linksByCollection = new HashMap<>();
        Set<Long> seriesIds = new HashSet<>();
        for (CollectionSeriesEntity link : allLinks) {
            linksByCollection.computeIfAbsent(link.getId().getCollectionId(), k -> new ArrayList<>()).add(link);
            seriesIds.add(link.getId().getSeriesId());
        }
        Map<Long, SeriesEntity> seriesById = seriesIds.isEmpty()
                ? Map.of()
                : seriesRepository.findAllById(seriesIds).stream()
                        .collect(Collectors.toMap(SeriesEntity::getId, Function.identity()));
        return collections.stream()
                .map(c -> toCollectionDto(c, linksByCollection.getOrDefault(c.getId(), List.of()), seriesById, access))
                .toList();
    }

    @PostMapping("/api/collections")
    public ResponseEntity<CollectionDto> createCollection(
            @Valid @RequestBody CollectionRequest request,
            Authentication authentication
    ) {
        long userId = requireUserId(authentication);
        ContentAccessService.AccessContext access = contentAccessService.resolveContext(authentication);
        String name = request.name().trim();
        if (collectionRepository.findByUserIdAndName(userId, name).isPresent()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "이미 존재하는 컬렉션입니다: " + name);
        }
        CollectionEntity entity = new CollectionEntity();
        entity.setUserId(userId);
        entity.setName(name);
        entity.setDescription((request.description() != null && !request.description().isBlank())
                ? request.description().trim()
                : null);
        return ResponseEntity.status(HttpStatus.CREATED).body(toCollectionDto(collectionRepository.save(entity), access));
    }

    @PutMapping("/api/collections/{id}")
    public CollectionDto updateCollection(
            @PathVariable long id,
            @Valid @RequestBody CollectionRequest request,
            Authentication authentication
    ) {
        long userId = requireUserId(authentication);
        CollectionEntity entity = collectionRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Collection not found: " + id));
        if (entity.getUserId() != userId) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Not your collection");
        }
        String name = request.name().trim();
        collectionRepository.findByUserIdAndName(userId, name)
                .filter(existing -> !Objects.equals(existing.getId(), entity.getId()))
                .ifPresent(existing -> {
                    throw new ResponseStatusException(HttpStatus.CONFLICT, "이미 존재하는 컬렉션입니다: " + name);
                });
        entity.setName(name);
        entity.setDescription((request.description() != null && !request.description().isBlank())
                ? request.description().trim()
                : null);
        return toCollectionDto(collectionRepository.save(entity), contentAccessService.resolveContext(authentication));
    }

    @DeleteMapping("/api/collections/{id}")
    public ResponseEntity<Void> deleteCollection(@PathVariable long id, Authentication authentication) {
        long userId = requireUserId(authentication);
        CollectionEntity entity = collectionRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Collection not found: " + id));
        if (entity.getUserId() != userId) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Not your collection");
        }
        collectionRepository.delete(entity);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/api/collections/{id}/series/{seriesId}")
    public CollectionDto addSeriesToCollection(
            @PathVariable long id,
            @PathVariable long seriesId,
            Authentication authentication
    ) {
        long userId = requireUserId(authentication);
        CollectionEntity collection = collectionRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Collection not found: " + id));
        if (collection.getUserId() != userId) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Not your collection");
        }
        contentAccessService.requireAccessibleSeries(authentication, seriesId);
        CollectionSeriesId csId = new CollectionSeriesId(id, seriesId);
        if (!collectionSeriesRepository.existsById(csId)) {
            CollectionSeriesEntity cs = new CollectionSeriesEntity();
            cs.setId(csId);
            collectionSeriesRepository.save(cs);
        }
        return toCollectionDto(collection, contentAccessService.resolveContext(authentication));
    }

    @DeleteMapping("/api/collections/{id}/series/{seriesId}")
    public CollectionDto removeSeriesFromCollection(
            @PathVariable long id,
            @PathVariable long seriesId,
            Authentication authentication
    ) {
        long userId = requireUserId(authentication);
        CollectionEntity collection = collectionRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Collection not found: " + id));
        if (collection.getUserId() != userId) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Not your collection");
        }
        CollectionSeriesId csId = new CollectionSeriesId(id, seriesId);
        if (collectionSeriesRepository.existsById(csId)) {
            collectionSeriesRepository.deleteById(csId);
        }
        return toCollectionDto(collection, contentAccessService.resolveContext(authentication));
    }

    private boolean canAccessBookmark(
            PageBookmarkEntity bookmark,
            ContentAccessService.AccessContext access,
            Map<Long, ChapterEntity> chaptersById,
            Map<Long, SeriesEntity> seriesById
    ) {
        if (access.admin()) {
            return true;
        }
        ChapterEntity chapter = chaptersById.get(bookmark.getChapterId());
        if (chapter == null) {
            return false;
        }
        if (!access.canAccessLibrary(chapter.getLibraryId())) {
            return false;
        }
        if (chapter.getSeriesId() != null) {
            SeriesEntity series = seriesById.get(chapter.getSeriesId());
            return series == null || access.canAccessSeries(series);
        }
        return true;
    }

    private BookmarkDto toBookmarkDto(PageBookmarkEntity e) {
        ChapterEntity chapter = chapterRepository.findById(e.getChapterId()).orElse(null);
        SeriesEntity series = (chapter != null && chapter.getSeriesId() != null)
                ? seriesRepository.findById(chapter.getSeriesId()).orElse(null)
                : null;
        return new BookmarkDto(
                e.getId(),
                e.getChapterId(),
                series != null ? series.getId() : 0L,
                series != null ? series.getTitle() : "",
                chapter != null ? chapter.getTitle() : "",
                e.getPageNumber(),
                e.getLabel(),
                e.getCreatedAt()
        );
    }

    private BookmarkDto toBookmarkDto(
            PageBookmarkEntity e,
            Map<Long, ChapterEntity> chaptersById,
            Map<Long, SeriesEntity> seriesById
    ) {
        ChapterEntity chapter = chaptersById.get(e.getChapterId());
        SeriesEntity series = (chapter != null && chapter.getSeriesId() != null)
                ? seriesById.get(chapter.getSeriesId())
                : null;
        return new BookmarkDto(
                e.getId(),
                e.getChapterId(),
                series != null ? series.getId() : 0L,
                series != null ? series.getTitle() : "",
                chapter != null ? chapter.getTitle() : "",
                e.getPageNumber(),
                e.getLabel(),
                e.getCreatedAt()
        );
    }

    private CollectionDto toCollectionDto(CollectionEntity c, ContentAccessService.AccessContext access) {
        List<CollectionSeriesEntity> links = collectionSeriesRepository
                .findByIdCollectionIdOrderBySortOrderAsc(c.getId());
        if (links.isEmpty()) {
            return toCollectionDto(c, links, Map.of(), access);
        }
        Set<Long> seriesIds = links.stream()
                .map(cs -> cs.getId().getSeriesId())
                .collect(Collectors.toSet());
        Map<Long, SeriesEntity> seriesById = seriesRepository.findAllById(seriesIds).stream()
                .collect(Collectors.toMap(SeriesEntity::getId, Function.identity()));
        return toCollectionDto(c, links, seriesById, access);
    }

    private CollectionDto toCollectionDto(
            CollectionEntity c,
            List<CollectionSeriesEntity> links,
            Map<Long, SeriesEntity> seriesById,
            ContentAccessService.AccessContext access
    ) {
        List<ApiDtos.SeriesDto> items = links.stream()
                .map(cs -> seriesById.get(cs.getId().getSeriesId()))
                .filter(Objects::nonNull)
                .filter(access::canAccessSeries)
                .map(ApiDtos.SeriesDto::from)
                .toList();
        return new CollectionDto(
                c.getId(),
                c.getName(),
                c.getDescription(),
                items.size(),
                items,
                c.getCreatedAt()
        );
    }

    private static long requireUserId(Authentication authentication) {
        if (authentication == null || !(authentication.getPrincipal() instanceof AuthenticatedUser user)) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Authentication required");
        }
        return user.userId();
    }

    public record BookmarkRequest(@Min(1) int pageNumber, String label, @Min(1) Long contentVersion) {
    }

    public record BookmarkDto(
            long id,
            long chapterId,
            long seriesId,
            String seriesTitle,
            String chapterTitle,
            int pageNumber,
            String label,
            String createdAt
    ) {
    }

    public record CollectionRequest(@NotBlank String name, String description) {
    }

    public record CollectionDto(
            long id,
            String name,
            String description,
            int seriesCount,
            List<ApiDtos.SeriesDto> series,
            String createdAt
    ) {
    }
}
