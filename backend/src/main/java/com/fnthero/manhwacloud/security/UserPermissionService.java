package com.fnthero.manhwacloud.security;

import com.fnthero.manhwacloud.domain.UserEntity;
import com.fnthero.manhwacloud.domain.UserPermission;
import com.fnthero.manhwacloud.domain.UserPermissionEntity;
import com.fnthero.manhwacloud.domain.UserPermissionId;
import com.fnthero.manhwacloud.domain.UserPermissionRepository;
import com.fnthero.manhwacloud.domain.UserRepository;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class UserPermissionService {

    private final UserPermissionRepository permissionRepository;
    private final UserRepository userRepository;
    private final UserAuthCache userAuthCache;

    public UserPermissionService(
            UserPermissionRepository permissionRepository,
            UserRepository userRepository,
            UserAuthCache userAuthCache
    ) {
        this.permissionRepository = permissionRepository;
        this.userRepository = userRepository;
        this.userAuthCache = userAuthCache;
    }

    @Transactional
    public void grantDefaultPermissions(long userId) {
        List<UserPermissionEntity> entities = new ArrayList<>();
        for (UserPermission perm : UserPermission.DEFAULT_PERMISSIONS) {
            entities.add(new UserPermissionEntity(new UserPermissionId(userId, perm.name())));
        }
        permissionRepository.saveAll(entities);
        userAuthCache.invalidate(userId);
    }

    @Transactional(readOnly = true)
    public List<String> getPermissionNames(long userId) {
        UserEntity user = userRepository.findById(userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "User not found: " + userId));
        return getPermissions(user).stream()
                .map(Enum::name)
                .sorted()
                .toList();
    }

    @Transactional(readOnly = true)
    public Set<UserPermission> getPermissions(UserEntity user) {
        if (user == null) {
            return EnumSet.noneOf(UserPermission.class);
        }
        if (isAdmin(user)) {
            return EnumSet.allOf(UserPermission.class);
        }
        EnumSet<UserPermission> result = EnumSet.noneOf(UserPermission.class);
        for (UserPermissionEntity entity : permissionRepository.findByIdUserId(user.getId())) {
            String raw = entity.getId().getPermission();
            if (raw != null) {
                try {
                    result.add(UserPermission.valueOf(raw));
                } catch (IllegalArgumentException ignored) {
                    // Ignore unknown legacy/future permission rows during reads.
                }
            }
        }
        return result;
    }

    @Transactional
    public List<String> replacePermissions(long userId, Collection<String> rawPermissions) {
        if (!userRepository.existsById(userId)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "User not found: " + userId);
        }
        EnumSet<UserPermission> parsed = EnumSet.noneOf(UserPermission.class);
        if (rawPermissions != null) {
            for (String raw : rawPermissions) {
                parsed.add(parsePermission(raw));
            }
        }
        permissionRepository.deleteByIdUserId(userId);
        permissionRepository.flush();
        if (!parsed.isEmpty()) {
            List<UserPermissionEntity> entities = parsed.stream()
                    .map(p -> new UserPermissionEntity(new UserPermissionId(userId, p.name())))
                    .toList();
            permissionRepository.saveAll(entities);
        }
        userAuthCache.invalidate(userId);
        return parsed.stream().map(Enum::name).sorted().toList();
    }

    public boolean hasPermission(UserEntity user, UserPermission permission) {
        if (user == null || permission == null) {
            return false;
        }
        if (isAdmin(user)) {
            return true;
        }
        return permissionRepository.existsByIdUserIdAndIdPermission(user.getId(), permission.name());
    }

    public boolean hasPermission(AuthenticatedUser user, UserPermission permission) {
        if (user == null || permission == null) {
            return false;
        }
        if (user.isAdmin()) {
            return true;
        }
        return permissionRepository.existsByIdUserIdAndIdPermission(user.userId(), permission.name());
    }

    public boolean hasPermission(Authentication authentication, UserPermission permission) {
        if (authentication != null && authentication.getPrincipal() instanceof AuthenticatedUser user) {
            return hasPermission(user, permission);
        }
        return false;
    }

    public void requirePermission(UserEntity user, UserPermission permission) {
        if (!hasPermission(user, permission)) {
            throw forbidden(permission);
        }
    }

    public void requirePermission(AuthenticatedUser user, UserPermission permission) {
        if (!hasPermission(user, permission)) {
            throw forbidden(permission);
        }
    }

    public void requirePermission(Authentication authentication, UserPermission permission) {
        if (!hasPermission(authentication, permission)) {
            throw forbidden(permission);
        }
    }

    private static UserPermission parsePermission(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "권한명이 비어 있습니다.");
        }
        String normalized = raw.trim().toUpperCase(Locale.ROOT);
        try {
            return UserPermission.valueOf(normalized);
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "유효하지 않은 권한명입니다: " + raw);
        }
    }

    private static boolean isAdmin(UserEntity user) {
        return "ADMIN".equalsIgnoreCase(user.getRole());
    }

    private static ResponseStatusException forbidden(UserPermission permission) {
        return new ResponseStatusException(HttpStatus.FORBIDDEN, "Missing permission: " + permission.name());
    }
}
