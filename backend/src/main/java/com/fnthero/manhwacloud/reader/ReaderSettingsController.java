package com.fnthero.manhwacloud.reader;

import com.fasterxml.jackson.databind.JsonNode;
import com.fnthero.manhwacloud.security.AuthenticatedUser;
import com.fnthero.manhwacloud.security.ContentAccessService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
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

    private final ContentAccessService access;

    public ReaderSettingsController(ReaderSettingsResolver resolver, ContentAccessService access) {
        this.resolver = resolver;
        this.access = access;
    }

    @GetMapping("/resolve")
    public ReaderSettingsResolver.ResolvedResponse resolve(
            @RequestParam long chapterId,
            @RequestParam(required = false) String deviceKey,
            Authentication authentication
    ) {
        AuthenticatedUser user = requireUser(authentication);
        access.requireAccessibleChapter(authentication, chapterId);
        try {
            return resolver.resolveForChapter(chapterId, user.userId(), device(deviceKey));
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, e.getMessage());
        }
    }

    @PutMapping("/batch")
    @Transactional
    public ResponseEntity<Void> saveDraft(@Valid @RequestBody SettingsDraft draft, Authentication authentication) {
        for (ReaderSettingsUpsertRequest change : draft.changes()) {
            upsert(change, authentication);
        }
        return ResponseEntity.noContent().build();
    }

    public record SettingsDraft(@NotNull @Size(max = 32) List<@NotNull @Valid ReaderSettingsUpsertRequest> changes) {}

    @PutMapping
    @Transactional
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

        // An omitted fitMode preserves the setting. An explicit null restores inheritance.
        JsonNode fitModeNode = request.fitMode();
        String fitMode = null;
        if (fitModeNode != null && !fitModeNode.isNull()) {
            if (!fitModeNode.isTextual()) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Fit mode must be one of: screen, height, width");
            }
            String candidate = fitModeNode.textValue();
            if (!"screen".equals(candidate) && !"height".equals(candidate) && !"width".equals(candidate)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Fit mode must be one of: screen, height, width");
            }
            fitMode = candidate;
        }

        String device = device(request.deviceKey());
        String scope = request.scopeType().toUpperCase(java.util.Locale.ROOT);
        JsonNode width = request.pageSize();
        Integer pageSize = width != null && !width.isNull() ? width.intValue() : null;
        if (pageSize != null && (!width.isIntegralNumber() || (pageSize != 1 && pageSize != 2))) {
            throw new IllegalArgumentException("Page size must be one or two");
        }
        if (!ReaderSettingsResolver.DEFAULT_DEVICE_KEY.equals(device)) {
            validateProfileTarget(authentication, scope, request.scopeId(), isPublic);
            resolver.saveProfile(scope, request.scopeId(), user.userId(), device, pageSize, width != null,
                    fitMode, fitModeNode != null);
            return ResponseEntity.noContent().build();
        }
        validateScopeTarget(authentication, scope, request.scopeId());
        long targetUserId = isPublic ? ReaderSettingsResolver.SHARED_USER_ID : user.userId();
        JsonNode first = request.firstPageSingle();
        if (first != null && !first.isNull() && !first.isBoolean()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Expected boolean");
        }
        var setting = resolver.upsert(
                request.scopeType().toUpperCase(),
                request.scopeId(),
                targetUserId,
                text(request.readDirection()),
                pageSize,
                first == null || first.isNull() ? null : first.booleanValue(),
                text(request.pageEffect()),
                webtoonSideMargin,
                margin != null && margin.isNull(),
                fitMode,
                fitModeNode != null && fitModeNode.isNull(),
                text(request.backgroundTheme())
        );
        if (width != null && width.isNull()) setting.setPageSize(null);
        if (request.backgroundTheme() != null && request.backgroundTheme().isNull()) setting.setBackgroundTheme(null);
        if (request.readDirection() != null && request.readDirection().isNull()) setting.setReadDirection(null);
        if (request.pageEffect() != null && request.pageEffect().isNull()) setting.setPageEffect(null);
        if (first != null && first.isNull()) setting.setFirstPageSingle(null);
        if (request.brightness() != null) setting.setBrightness(integer(request.brightness(), 50, 150));
        if (request.contrast() != null) setting.setContrast(integer(request.contrast(), 50, 150));
        if (request.gutter() != null) setting.setGutter(integer(request.gutter(), 0, 64));
        if (request.autoHideMs() != null) setting.setAutoHideMs(integer(request.autoHideMs(), 0, 30000));
        return ResponseEntity.noContent().build();
    }

    private static String text(JsonNode node) {
        if (node == null || node.isNull()) return null;
        if (!node.isTextual()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Expected text");
        return node.textValue();
    }

    private static Integer integer(JsonNode node, int min, int max) {
        if (node.isNull()) return null;
        if (!node.isIntegralNumber() || !node.canConvertToInt() || node.intValue() < min || node.intValue() > max) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid reader control value");
        }
        return node.intValue();
    }

    @DeleteMapping
    public ResponseEntity<Void> delete(
            @RequestParam String scopeType,
            @RequestParam long scopeId,
            @RequestParam(required = false, defaultValue = "false") boolean isPublic,
            @RequestParam(required = false) String deviceKey,
            Authentication authentication
    ) {
        AuthenticatedUser user = requireUser(authentication);
        boolean shared = isPublic || "LIBRARY".equalsIgnoreCase(scopeType);
        if (shared && !user.isAdmin()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Only administrators can delete shared reader settings");
        }
        String device = device(deviceKey);
        String scope = scopeType.toUpperCase(java.util.Locale.ROOT);
        if (!ReaderSettingsResolver.DEFAULT_DEVICE_KEY.equals(device)) {
            validateProfileTarget(authentication, scope, scopeId, shared);
            resolver.deleteProfile(scope, scopeId, user.userId(), device);
            return ResponseEntity.noContent().build();
        }
        validateScopeTarget(authentication, scope, scopeId);
        long targetUserId = shared ? ReaderSettingsResolver.SHARED_USER_ID : user.userId();
        resolver.delete(scope, scopeId, targetUserId);
        return ResponseEntity.noContent().build();
    }

    private void validateScopeTarget(Authentication authentication, String scope, long id) {
        switch (scope) {
            case "CHAPTER" -> access.requireAccessibleChapter(authentication, id);
            case "SERIES" -> access.requireAccessibleSeries(authentication, id);
            case "LIBRARY" -> {
                // LIBRARY settings are restricted to ADMIN callers above.
            }
            default -> throw new IllegalArgumentException("Unknown reader settings scope");
        }
    }

    private void validateProfileTarget(Authentication authentication, String scope, long id, boolean shared) {
        if (shared) throw new IllegalArgumentException("Device profiles must be personal");
        switch (scope) {
            case "CHAPTER" -> access.requireAccessibleChapter(authentication, id);
            case "SERIES" -> access.requireAccessibleSeries(authentication, id);
            default -> throw new IllegalArgumentException("Device profiles support series and chapters");
        }
    }

    private static String device(String key) {
        if (key == null) return ReaderSettingsResolver.DEFAULT_DEVICE_KEY;
        return switch (key) {
            case "DEFAULT", "PHONE", "TABLET", "PC" -> key;
            default -> throw new IllegalArgumentException("Unknown reader profile");
        };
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
            String deviceKey,
            JsonNode readDirection,
            JsonNode pageSize,
            JsonNode firstPageSingle,
            JsonNode pageEffect,
            JsonNode webtoonSideMargin,
            JsonNode fitMode,
            JsonNode backgroundTheme,
            JsonNode brightness,
            JsonNode contrast,
            JsonNode gutter,
            JsonNode autoHideMs
    ) {
    }
}
