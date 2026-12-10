package com.fnthero.manhwacloud.api;

import com.fnthero.manhwacloud.security.AuthenticatedUser;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
public class ReadingProgressController {

    private final ReadingProgressBatchService batchService;

    public ReadingProgressController(ReadingProgressBatchService batchService) {
        this.batchService = batchService;
    }

    @PostMapping("/api/chapters/{chapterId}/read")
    public ReadingProgressBatchService.BatchReadResponse markChapterRead(
            @PathVariable long chapterId,
            Authentication authentication
    ) {
        AuthenticatedUser user = requireUser(authentication);
        return batchService.markChapterRead(user.userId(), chapterId);
    }

    @DeleteMapping("/api/chapters/{chapterId}/read")
    public ReadingProgressBatchService.BatchReadResponse markChapterUnread(
            @PathVariable long chapterId,
            Authentication authentication
    ) {
        AuthenticatedUser user = requireUser(authentication);
        return batchService.markChapterUnread(user.userId(), chapterId);
    }

    @PostMapping("/api/chapters/{chapterId}/read-previous")
    public ReadingProgressBatchService.BatchReadResponse markPreviousChaptersRead(
            @PathVariable long chapterId,
            Authentication authentication
    ) {
        AuthenticatedUser user = requireUser(authentication);
        return batchService.markPreviousChaptersRead(user.userId(), chapterId);
    }

    @PostMapping("/api/volumes/{volumeId}/read")
    public ReadingProgressBatchService.BatchReadResponse markVolumeRead(
            @PathVariable long volumeId,
            Authentication authentication
    ) {
        AuthenticatedUser user = requireUser(authentication);
        return batchService.markVolumeRead(user.userId(), volumeId);
    }

    @DeleteMapping("/api/volumes/{volumeId}/read")
    public ReadingProgressBatchService.BatchReadResponse markVolumeUnread(
            @PathVariable long volumeId,
            Authentication authentication
    ) {
        AuthenticatedUser user = requireUser(authentication);
        return batchService.markVolumeUnread(user.userId(), volumeId);
    }

    @PostMapping("/api/series/{seriesId}/read")
    public ReadingProgressBatchService.BatchReadResponse markSeriesRead(
            @PathVariable long seriesId,
            Authentication authentication
    ) {
        AuthenticatedUser user = requireUser(authentication);
        return batchService.markSeriesRead(user.userId(), seriesId);
    }

    @DeleteMapping("/api/series/{seriesId}/read")
    public ReadingProgressBatchService.BatchReadResponse markSeriesUnread(
            @PathVariable long seriesId,
            Authentication authentication
    ) {
        AuthenticatedUser user = requireUser(authentication);
        return batchService.markSeriesUnread(user.userId(), seriesId);
    }

    private static AuthenticatedUser requireUser(Authentication authentication) {
        if (authentication == null || !(authentication.getPrincipal() instanceof AuthenticatedUser user)) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Authentication required");
        }
        return user;
    }
}
