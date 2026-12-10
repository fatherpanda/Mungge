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
import com.fnthero.manhwacloud.domain.WantToReadEntity;
import com.fnthero.manhwacloud.domain.WantToReadId;
import com.fnthero.manhwacloud.domain.WantToReadRepository;
import com.fnthero.manhwacloud.security.AuthenticatedUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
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

    public UserExtrasController(
            WantToReadRepository wantToReadRepository,
            PageBookmarkRepository bookmarkRepository,
            CollectionRepository collectionRepository,
            CollectionSeriesRepository collectionSeriesRepository,
            SeriesRepository seriesRepository,
            ChapterRepository chapterRepository
    ) {
        this.wantToReadRepository = wantToReadRepository;
        this.bookmarkRepository = bookmarkRepository;
        this.collectionRepository = collectionRepository;
        this.collectionSeriesRepository = collectionSeriesRepository;
        this.seriesRepository = seriesRepository;
        this.chapterRepository = chapterRepository;
    }

    // -------------------------------------------------------------------------
    // Want To Read
    // -------------------------------------------------------------------------

    @GetMapping("/api/want-to-read")
    public List<ApiDtos.SeriesDto> listWantToRead(Authentication authentication) {
        long userId = requireUserId(authentication);
        return wantToReadRepository.findByIdUserIdOrderByCreatedAtDesc(userId).stream()
                .map(w -> seriesRepository.findById(w.getId().getSeriesId()).orElse(null))
                .filter(Objects::nonNull)
                .map(ApiDtos.SeriesDto::from)
                .toList();
    }

    @GetMapping("/api/want-to-read/{seriesId}/status")
    public Map<String, Boolean> getWantToReadStatus(@PathVariable long seriesId, Authentication authentication) {
        long userId = requireUserId(authentication);
        boolean exists = wantToReadRepository.existsById(new WantToReadId(userId, seriesId));
        return Map.of("wantToRead", exists);
    }

    @PostMapping("/api/want-to-read/{seriesId}")
    public Map<String, Boolean> addWantToRead(@PathVariable long seriesId, Authentication authentication) {
        long userId = requireUserId(authentication);
        if (!seriesRepository.existsById(seriesId)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Series not found: " + seriesId);
        }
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
        List<PageBookmarkEntity> entities = chapterId != null
                ? bookmarkRepository.findByUserIdAndChapterIdOrderByPageNumberAsc(userId, chapterId)
                : bookmarkRepository.findByUserIdOrderByCreatedAtDesc(userId);
        return entities.stream().map(this::toBookmarkDto).toList();
    }

    @PostMapping("/api/chapters/{chapterId}/bookmarks")
    public BookmarkDto upsertBookmark(
            @PathVariable long chapterId,
            @Valid @RequestBody BookmarkRequest request,
            Authentication authentication
    ) {
        long userId = requireUserId(authentication);
        if (!chapterRepository.existsById(chapterId)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Chapter not found: " + chapterId);
        }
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
        return collectionRepository.findByUserIdOrderByIdAsc(userId).stream()
                .map(this::toCollectionDto)
                .toList();
    }

    @PostMapping("/api/collections")
    public ResponseEntity<CollectionDto> createCollection(
            @Valid @RequestBody CollectionRequest request,
            Authentication authentication
    ) {
        long userId = requireUserId(authentication);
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
        return ResponseEntity.status(HttpStatus.CREATED).body(toCollectionDto(collectionRepository.save(entity)));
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
        if (!seriesRepository.existsById(seriesId)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Series not found: " + seriesId);
        }
        CollectionSeriesId csId = new CollectionSeriesId(id, seriesId);
        if (!collectionSeriesRepository.existsById(csId)) {
            CollectionSeriesEntity cs = new CollectionSeriesEntity();
            cs.setId(csId);
            collectionSeriesRepository.save(cs);
        }
        return toCollectionDto(collection);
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
        return toCollectionDto(collection);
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

    private CollectionDto toCollectionDto(CollectionEntity c) {
        List<ApiDtos.SeriesDto> items = collectionSeriesRepository
                .findByIdCollectionIdOrderBySortOrderAsc(c.getId()).stream()
                .map(cs -> seriesRepository.findById(cs.getId().getSeriesId()).orElse(null))
                .filter(Objects::nonNull)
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

    public record BookmarkRequest(@Min(1) int pageNumber, String label) {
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
