package com.fnthero.manhwacloud.reader;

import com.fasterxml.jackson.databind.JsonNode;
import com.fnthero.manhwacloud.security.AuthenticatedUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/reader-settings")
public class ReaderSettingsController {

    private final ReaderSettingsResolver resolver;

    public ReaderSettingsController(ReaderSettingsResolver resolver) {
        this.resolver = resolver;
    }

    @GetMapping("/resolve")
    public ReaderSettingsResolver.ResolvedResponse resolve(
            @RequestParam long chapterId,
            Authentication authentication
    ) {
        AuthenticatedUser user = requireUser(authentication);
        try {
            return resolver.resolveForChapter(chapterId, user.userId());
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, e.getMessage());
        }
    }

    @PutMapping
    public ResponseEntity<Void> upsert(
            @Valid @RequestBody ReaderSettingsUpsertRequest request,
            Authentication authentication
    ) {
        AuthenticatedUser user = requireUser(authentication);
        boolean isPublic = Boolean.TRUE.equals(request.isPublic())
                || "LIBRARY".equalsIgnoreCase(request.scopeType());
        if (isPublic && !user.isAdmin()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Only administrators can modify shared reader settings");
        }

        // An omitted margin preserves the setting. An explicit null restores inheritance.
        JsonNode margin = request.webtoonSideMargin();
        Integer webtoonSideMargin = null;
        if (margin != null && !margin.isNull()) {
            if (!margin.isIntegralNumber() || !margin.canConvertToInt() || margin.intValue() < 0 || margin.intValue() > 40) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Webtoon side margin must be an integer between 0 and 40");
            }
            webtoonSideMargin = margin.intValue();
        }

        long targetUserId = isPublic ? ReaderSettingsResolver.SHARED_USER_ID : user.userId();
        resolver.upsert(
                request.scopeType().toUpperCase(),
                request.scopeId(),
                targetUserId,
                request.readDirection(),
                request.pageSize(),
                request.firstPageSingle(),
                request.pageEffect(),
                webtoonSideMargin,
                margin != null && margin.isNull(),
                request.backgroundTheme()
        );
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping
    public ResponseEntity<Void> delete(
            @RequestParam String scopeType,
            @RequestParam long scopeId,
            @RequestParam(required = false, defaultValue = "false") boolean isPublic,
            Authentication authentication
    ) {
        AuthenticatedUser user = requireUser(authentication);
        boolean shared = isPublic || "LIBRARY".equalsIgnoreCase(scopeType);
        if (shared && !user.isAdmin()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Only administrators can delete shared reader settings");
        }
        long targetUserId = shared ? ReaderSettingsResolver.SHARED_USER_ID : user.userId();
        resolver.delete(scopeType.toUpperCase(), scopeId, targetUserId);
        return ResponseEntity.noContent().build();
    }

    private static AuthenticatedUser requireUser(Authentication authentication) {
        if (authentication == null || !(authentication.getPrincipal() instanceof AuthenticatedUser user)) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Authentication required");
        }
        return user;
    }

    public record ReaderSettingsUpsertRequest(
            @NotBlank String scopeType,
            @NotNull Long scopeId,
            Boolean isPublic,
            String readDirection,
            Integer pageSize,
            Boolean firstPageSingle,
            String pageEffect,
            JsonNode webtoonSideMargin,
            String backgroundTheme
    ) {
    }
}
