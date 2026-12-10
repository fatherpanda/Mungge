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
@RequestMapping("/api/smart-filters")
public class SmartFilterController {

    private final SmartFilterService smartFilterService;

    public SmartFilterController(SmartFilterService smartFilterService) {
        this.smartFilterService = smartFilterService;
    }

    @GetMapping
    public List<SmartFilterService.SmartFilterDto> listSmartFilters(Authentication authentication) {
        AuthenticatedUser user = requireUser(authentication);
        return smartFilterService.listSmartFilters(user.userId());
    }

    @PostMapping
    public ResponseEntity<SmartFilterService.SmartFilterDto> createSmartFilter(
            @Valid @RequestBody CreateSmartFilterRequest request,
            Authentication authentication
    ) {
        AuthenticatedUser user = requireUser(authentication);
        boolean pinned = Boolean.TRUE.equals(request.pinned());
        SmartFilterService.SmartFilterDto created =
                smartFilterService.createSmartFilter(user.userId(), request.name(), request.criteria(), pinned);
        return ResponseEntity.status(HttpStatus.CREATED).body(created);
    }

    @PutMapping("/{id}")
    public SmartFilterService.SmartFilterDto updateSmartFilter(
            @PathVariable long id,
            @Valid @RequestBody UpdateSmartFilterRequest request,
            Authentication authentication
    ) {
        AuthenticatedUser user = requireUser(authentication);
        return smartFilterService.updateSmartFilter(
                user.userId(),
                id,
                request.name(),
                request.criteria(),
                request.pinned(),
                request.sortOrder()
        );
    }

    @PutMapping("/reorder")
    public List<SmartFilterService.SmartFilterDto> reorderSmartFilters(
            @Valid @RequestBody ReorderSmartFiltersRequest request,
            Authentication authentication
    ) {
        AuthenticatedUser user = requireUser(authentication);
        return smartFilterService.reorderSmartFilters(user.userId(), request.filterIds());
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> deleteSmartFilter(
            @PathVariable long id,
            Authentication authentication
    ) {
        AuthenticatedUser user = requireUser(authentication);
        smartFilterService.deleteSmartFilter(user.userId(), id);
        return ResponseEntity.noContent().build();
    }

    private static AuthenticatedUser requireUser(Authentication authentication) {
        if (authentication == null || !(authentication.getPrincipal() instanceof AuthenticatedUser user)) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Authentication required");
        }
        return user;
    }

    public record CreateSmartFilterRequest(
            @NotBlank String name,
            SmartFilterCriteria criteria,
            Boolean pinned
    ) {
    }

    public record UpdateSmartFilterRequest(
            String name,
            SmartFilterCriteria criteria,
            Boolean pinned,
            Integer sortOrder
    ) {
    }

    public record ReorderSmartFiltersRequest(
            @NotNull List<Long> filterIds
    ) {
    }
}
