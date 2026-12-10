package com.fnthero.manhwacloud.api;

import com.fnthero.manhwacloud.security.AuthenticatedUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/reading-lists")
public class ReadingListController {

    private final ReadingListService readingListService;

    public ReadingListController(ReadingListService readingListService) {
        this.readingListService = readingListService;
    }

    @GetMapping
    public List<ReadingListService.ReadingListSummaryDto> listReadingLists(Authentication authentication) {
        AuthenticatedUser user = requireUser(authentication);
        return readingListService.listReadingLists(user.userId());
    }

    @PostMapping
    public ResponseEntity<ReadingListService.ReadingListSummaryDto> createReadingList(
            @Valid @RequestBody ReadingListUpsertRequest request,
            Authentication authentication
    ) {
        AuthenticatedUser user = requireUser(authentication);
        ReadingListService.ReadingListSummaryDto created =
                readingListService.createReadingList(user.userId(), request.name(), request.description());
        return ResponseEntity.status(HttpStatus.CREATED).body(created);
    }

    @GetMapping("/{id}")
    public ReadingListService.ReadingListDetailDto getReadingListDetail(
            @PathVariable long id,
            Authentication authentication
    ) {
        AuthenticatedUser user = requireUser(authentication);
        return readingListService.getReadingListDetail(user.userId(), id);
    }

    @PutMapping("/{id}")
    public ReadingListService.ReadingListSummaryDto updateReadingList(
            @PathVariable long id,
            @Valid @RequestBody ReadingListUpsertRequest request,
            Authentication authentication
    ) {
        AuthenticatedUser user = requireUser(authentication);
        return readingListService.updateReadingList(user.userId(), id, request.name(), request.description());
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> deleteReadingList(
            @PathVariable long id,
            Authentication authentication
    ) {
        AuthenticatedUser user = requireUser(authentication);
        readingListService.deleteReadingList(user.userId(), id);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{id}/items")
    public ReadingListService.ReadingListDetailDto addItems(
            @PathVariable long id,
            @RequestBody(required = false) AddReadingListItemsRequest request,
            Authentication authentication
    ) {
        AuthenticatedUser user = requireUser(authentication);
        List<Long> chapterIds = request != null ? request.chapterIds() : null;
        Long volumeId = request != null ? request.volumeId() : null;
        Long seriesId = request != null ? request.seriesId() : null;
        return readingListService.addItems(user.userId(), id, chapterIds, volumeId, seriesId);
    }

    @PutMapping("/{id}/items/reorder")
    public ReadingListService.ReadingListDetailDto reorderItems(
            @PathVariable long id,
            @Valid @RequestBody ReorderReadingListItemsRequest request,
            Authentication authentication
    ) {
        AuthenticatedUser user = requireUser(authentication);
        return readingListService.reorderItems(user.userId(), id, request.chapterIds());
    }

    @DeleteMapping("/{id}/items/{chapterId}")
    public ReadingListService.ReadingListDetailDto removeItem(
            @PathVariable long id,
            @PathVariable long chapterId,
            Authentication authentication
    ) {
        AuthenticatedUser user = requireUser(authentication);
        return readingListService.removeItem(user.userId(), id, chapterId);
    }

    private static AuthenticatedUser requireUser(Authentication authentication) {
        if (authentication == null || !(authentication.getPrincipal() instanceof AuthenticatedUser user)) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Authentication required");
        }
        return user;
    }

    public record ReadingListUpsertRequest(@NotBlank String name, String description) {
    }

    public record AddReadingListItemsRequest(List<Long> chapterIds, Long volumeId, Long seriesId) {
    }

    public record ReorderReadingListItemsRequest(@NotNull List<Long> chapterIds) {
    }
}
