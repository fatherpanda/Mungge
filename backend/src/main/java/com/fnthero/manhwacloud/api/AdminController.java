package com.fnthero.manhwacloud.api;

import com.fnthero.manhwacloud.backup.DatabaseBackupScheduler;
import com.fnthero.manhwacloud.cache.CacheEvictionScheduler;
import com.fnthero.manhwacloud.cache.ChapterCacheResolver;
import com.fnthero.manhwacloud.config.AppProperties;
import com.fnthero.manhwacloud.domain.BackupHistoryEntity;
import com.fnthero.manhwacloud.domain.BackupHistoryRepository;
import com.fnthero.manhwacloud.domain.ChapterEntity;
import com.fnthero.manhwacloud.domain.ChapterRepository;
import com.fnthero.manhwacloud.domain.IngestJobEntity;
import com.fnthero.manhwacloud.domain.IngestJobRepository;
import com.fnthero.manhwacloud.domain.LibraryEntity;
import com.fnthero.manhwacloud.domain.LibraryRepository;
import com.fnthero.manhwacloud.domain.UserEntity;
import com.fnthero.manhwacloud.domain.UserRepository;
import com.fnthero.manhwacloud.gdrive.DriveFolderItem;
import com.fnthero.manhwacloud.gdrive.GoogleDriveOAuthService;
import com.fnthero.manhwacloud.security.AuthController;
import com.fnthero.manhwacloud.security.AuthenticatedUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Stream;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/admin")
public class AdminController {

    private final GoogleDriveOAuthService oauthService;
    private final CacheEvictionScheduler cacheEvictionScheduler;
    private final IngestJobRepository ingestJobRepository;
    private final BackupHistoryRepository backupHistoryRepository;
    private final DatabaseBackupScheduler backupScheduler;
    private final UserRepository userRepository;
    private final ChapterRepository chapterRepository;
    private final LibraryRepository libraryRepository;
    private final ChapterCacheResolver cacheResolver;
    private final PasswordEncoder passwordEncoder;
    private final AppProperties appProperties;

    public AdminController(
            GoogleDriveOAuthService oauthService,
            CacheEvictionScheduler cacheEvictionScheduler,
            IngestJobRepository ingestJobRepository,
            BackupHistoryRepository backupHistoryRepository,
            DatabaseBackupScheduler backupScheduler,
            UserRepository userRepository,
            ChapterRepository chapterRepository,
            LibraryRepository libraryRepository,
            ChapterCacheResolver cacheResolver,
            PasswordEncoder passwordEncoder,
            AppProperties appProperties
    ) {
        this.oauthService = oauthService;
        this.cacheEvictionScheduler = cacheEvictionScheduler;
        this.ingestJobRepository = ingestJobRepository;
        this.backupHistoryRepository = backupHistoryRepository;
        this.backupScheduler = backupScheduler;
        this.userRepository = userRepository;
        this.chapterRepository = chapterRepository;
        this.libraryRepository = libraryRepository;
        this.cacheResolver = cacheResolver;
        this.passwordEncoder = passwordEncoder;
        this.appProperties = appProperties;
    }

    @GetMapping("/gdrive/status")
    public GDriveStatusDto getGDriveStatus() {
        return toGDriveStatusDto(
                oauthService.getConnectionStatus(),
                chapterRepository.countByStorageTypeIgnoreCase("GDRIVE_ENC")
        );
    }

    @PostMapping("/gdrive/disconnect")
    public Map<String, Object> disconnectGDrive(@RequestBody(required = false) DisconnectRequest request) {
        boolean restoreToLocal = request != null && request.restoreToLocal();
        int restoredCount = 0;
        if (restoreToLocal) {
            List<ChapterEntity> cloudChapters = chapterRepository.findByStorageTypeIgnoreCase("GDRIVE_ENC");
            for (ChapterEntity ch : cloudChapters) {
                try {
                    cacheResolver.restoreChapterLocally(ch.getId());
                    restoredCount++;
                } catch (IOException e) {
                    throw new ResponseStatusException(
                            HttpStatus.INTERNAL_SERVER_ERROR,
                            "로컬 복원 중 오류가 발생했습니다 (" + ch.getTitle() + "): " + e.getMessage(),
                            e
                    );
                }
            }
            for (LibraryEntity lib : libraryRepository.findAll()) {
                if ("GDRIVE_ENC".equalsIgnoreCase(lib.getDefaultStorageType())) {
                    lib.setDefaultStorageType("LOCAL");
                    libraryRepository.save(lib);
                }
            }
        }
        oauthService.disconnect();
        return Map.of("disconnected", true, "restoredCount", restoredCount);
    }

    @GetMapping("/gdrive/config")
    public GDriveConfigDto getGDriveConfig() {
        return toGDriveConfigDto(oauthService.getClientConfigSummary());
    }

    @PutMapping("/gdrive/config")
    public GDriveConfigDto saveGDriveConfig(@RequestBody GDriveConfigRequest request) {
        if (request != null) {
            oauthService.saveClientConfig(request.clientId(), request.clientSecret(), request.redirectUri());
        }
        return toGDriveConfigDto(oauthService.getClientConfigSummary());
    }

    @PostMapping("/gdrive/test")
    public GDriveTestResultDto testGDriveConnection() {
        GoogleDriveOAuthService.TestConnectionResult result = oauthService.testConnection();
        long usedBytes = result.quota() != null ? result.quota().usageBytes() : 0L;
        long totalBytes = result.quota() != null ? result.quota().limitBytes() : 0L;
        return new GDriveTestResultDto(result.success(), result.message(), usedBytes, totalBytes);
    }

    @GetMapping("/gdrive/folders")
    public List<DriveFolderItem> listGDriveFolders() {
        try {
            return oauthService.listFolders();
        } catch (IllegalStateException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage(), e);
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Google Drive 폴더 목록 조회 실패: " + e.getMessage(), e);
        }
    }

    @PutMapping("/gdrive/folder")
    public GDriveStatusDto selectGDriveFolder(@RequestBody GDriveFolderSelectRequest request) {
        try {
            String folderId = request != null ? request.folderId() : null;
            String newFolderName = request != null ? request.newFolderName() : null;
            return toGDriveStatusDto(
                    oauthService.selectTargetFolder(folderId, newFolderName),
                    chapterRepository.countByStorageTypeIgnoreCase("GDRIVE_ENC")
            );
        } catch (IllegalArgumentException | IllegalStateException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage(), e);
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Google Drive 대상 폴더 설정 실패: " + e.getMessage(), e);
        }
    }

    @GetMapping("/gdrive/auth-url")
    public Map<String, String> getGDriveAuthUrl() {
        try {
            GoogleDriveOAuthService.AuthorizationUrlResult result = oauthService.createAuthorizationUrl();
            return Map.of("url", result.authorizationUrl());
        } catch (IllegalStateException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage());
        }
    }

    @GetMapping("/gdrive/callback")
    public ResponseEntity<Void> handleGDriveCallback(
            @RequestParam String code,
            @RequestParam String state
    ) {
        try {
            oauthService.handleCallback(code, state);
            return ResponseEntity.status(HttpStatus.FOUND)
                    .header(HttpHeaders.LOCATION, URI.create("/settings?tab=cloud&gdrive=connected").toString())
                    .build();
        } catch (SecurityException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage(), e);
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "OAuth2 callback failed: " + e.getMessage(), e);
        }
    }

    @GetMapping("/cache/status")
    public CacheEvictionScheduler.CacheStatus getCacheStatus() {
        return cacheEvictionScheduler.getCacheStatus();
    }

    @PostMapping("/cache/evict")
    public Map<String, Object> evictCache(@RequestBody(required = false) CacheEvictRequest request) {
        String mode = (request != null && request.mode() != null) ? request.mode() : "normal";
        int evicted;
        if ("all".equalsIgnoreCase(mode)) {
            evicted = cacheEvictionScheduler.evictAllUnused();
        } else {
            long maxBytes = cacheEvictionScheduler.getCacheStatus().maxBytes();
            evicted = cacheEvictionScheduler.runEvictionPass(Instant.now(), maxBytes);
        }
        return Map.of("mode", mode, "evictedCount", evicted);
    }

    @GetMapping("/ingest/jobs")
    public List<ApiDtos.IngestJobDto> listIngestJobs() {
        return ingestJobRepository.findAll().stream()
                .sorted(Comparator.comparing(IngestJobEntity::getCreatedAt, Comparator.nullsLast(Comparator.reverseOrder())))
                .map(ApiDtos.IngestJobDto::from)
                .toList();
    }

    @GetMapping("/backups")
    public List<ApiDtos.BackupItemDto> listBackups() {
        return backupHistoryRepository.findAllByOrderByCreatedAtDesc().stream()
                .map(ApiDtos.BackupItemDto::from)
                .toList();
    }

    @PostMapping("/backups/run")
    public ApiDtos.BackupItemDto runBackupNow() {
        BackupHistoryEntity history = backupScheduler.runBackupNow();
        return ApiDtos.BackupItemDto.from(history);
    }

    @GetMapping("/users")
    public List<AuthController.UserDto> listUsers() {
        return userRepository.findAll().stream()
                .map(AuthController.UserDto::from)
                .toList();
    }

    @PostMapping("/users")
    public ResponseEntity<AuthController.UserDto> createUser(@Valid @RequestBody CreateUserRequest request) {
        String username = request.username().trim();
        if (userRepository.findByUsername(username).isPresent()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "이미 존재하는 사용자 이름입니다: " + username);
        }
        UserEntity user = new UserEntity();
        user.setUsername(username);
        user.setPasswordHash(passwordEncoder.encode(request.password()));
        user.setRole(normalizeRole(request.role()));
        user.setMaxAgeRating(normalizeAgeRating(request.maxAgeRating()));
        UserEntity saved = userRepository.save(user);
        return ResponseEntity.status(HttpStatus.CREATED).body(AuthController.UserDto.from(saved));
    }

    @PutMapping("/users/{id}")
    public AuthController.UserDto updateUser(
            @PathVariable long id,
            @RequestBody UpdateUserRequest request
    ) {
        UserEntity user = userRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "User not found: " + id));
        boolean invalidateSessions = false;
        if (request.role() != null && !request.role().isBlank()) {
            String nextRole = normalizeRole(request.role());
            if (!nextRole.equals(user.getRole())) {
                user.setRole(nextRole);
                invalidateSessions = true;
            }
        }
        if (request.maxAgeRating() != null && !request.maxAgeRating().isBlank()) {
            String nextRating = normalizeAgeRating(request.maxAgeRating());
            if (!nextRating.equals(user.getMaxAgeRating())) {
                user.setMaxAgeRating(nextRating);
                invalidateSessions = true;
            }
        }
        if (request.newPassword() != null && !request.newPassword().isBlank()) {
            if (request.newPassword().length() < 4) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "비밀번호는 4자 이상이어야 합니다.");
            }
            user.setPasswordHash(passwordEncoder.encode(request.newPassword()));
            invalidateSessions = true;
        }
        if (invalidateSessions) {
            user.setTokenVersion(user.getTokenVersion() + 1);
        }
        return AuthController.UserDto.from(userRepository.save(user));
    }

    @DeleteMapping("/users/{id}")
    public ResponseEntity<Void> deleteUser(@PathVariable long id, Authentication authentication) {
        if (authentication != null && authentication.getPrincipal() instanceof AuthenticatedUser current
                && current.userId() == id) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "현재 로그인한 관리자 계정은 삭제할 수 없습니다.");
        }
        UserEntity user = userRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "User not found: " + id));
        if ("ADMIN".equalsIgnoreCase(user.getRole())) {
            long adminCount = userRepository.findAll().stream()
                    .filter(u -> "ADMIN".equalsIgnoreCase(u.getRole()))
                    .count();
            if (adminCount <= 1) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "마지막 관리자 계정은 삭제할 수 없습니다.");
            }
        }
        userRepository.delete(user);
        return ResponseEntity.noContent().build();
    }

    private static String normalizeRole(String role) {
        if (role != null && "ADMIN".equalsIgnoreCase(role.trim())) {
            return "ADMIN";
        }
        return "USER";
    }

    private static String normalizeAgeRating(String rating) {
        if (rating == null || rating.isBlank()) {
            return "ADULT";
        }
        String upper = rating.trim().toUpperCase(Locale.ROOT);
        return switch (upper) {
            case "EVERYONE", "TEEN", "MATURE", "ADULT" -> upper;
            default -> "ADULT";
        };
    }

    public record CreateUserRequest(
            @NotBlank String username,
            @NotBlank String password,
            String role,
            String maxAgeRating
    ) {
    }

    public record UpdateUserRequest(
            String role,
            String maxAgeRating,
            String newPassword
    ) {
    }

    @GetMapping("/filesystem/dirs")
    public FilesystemDirsResponse listDirectories(@RequestParam(required = false) String path) {
        Path rootPath = appProperties.basePath();
        Path realRoot;
        try {
            realRoot = Files.exists(rootPath) ? rootPath.toRealPath() : rootPath;
        } catch (IOException e) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "루트 디렉터리 확인 실패", e);
        }

        Path targetPath;
        if (path == null || path.isBlank()) {
            targetPath = rootPath;
        } else {
            Path parsed;
            try {
                parsed = Path.of(path.trim());
            } catch (InvalidPathException e) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "잘못된 경로 형식입니다.", e);
            }
            targetPath = parsed.isAbsolute()
                    ? parsed.normalize()
                    : rootPath.resolve(parsed).normalize();
        }

        if (!targetPath.startsWith(rootPath)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "허용되지 않은 경로입니다.");
        }
        if (!Files.exists(targetPath) || !Files.isDirectory(targetPath)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "존재하지 않는 디렉터리입니다.");
        }

        try {
            Path realTarget = targetPath.toRealPath();
            if (!realTarget.startsWith(realRoot)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "허용되지 않은 경로입니다.");
            }
        } catch (IOException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "경로 접근에 실패했습니다.", e);
        }

        List<DirEntryDto> directories;
        try (Stream<Path> stream = Files.list(targetPath)) {
            directories = stream
                    .filter(Files::isDirectory)
                    .filter(p -> {
                        String name = p.getFileName() != null ? p.getFileName().toString() : "";
                        if (name.isEmpty() || name.startsWith(".") || "@eaDir".equals(name)) {
                            return false;
                        }
                        try {
                            return p.toRealPath().startsWith(realRoot);
                        } catch (IOException e) {
                            return false;
                        }
                    })
                    .map(p -> new DirEntryDto(
                            p.getFileName().toString(),
                            p.toAbsolutePath().normalize().toString()
                    ))
                    .sorted(Comparator.comparing(DirEntryDto::name, String.CASE_INSENSITIVE_ORDER))
                    .toList();
        } catch (IOException e) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "디렉터리 목록 조회 실패", e);
        }

        String parentPath = targetPath.equals(rootPath)
                ? null
                : targetPath.getParent().toString();

        return new FilesystemDirsResponse(
                targetPath.toString(),
                parentPath,
                rootPath.toString(),
                directories
        );
    }

    private static GDriveStatusDto toGDriveStatusDto(
            GoogleDriveOAuthService.ConnectionStatus status,
            long gdriveChapterCount
    ) {
        long usedBytes = status.quota() != null ? status.quota().usageBytes() : 0L;
        long totalBytes = status.quota() != null ? status.quota().limitBytes() : 0L;
        String oauthStatus = status.connected() ? "PRODUCTION" : "DISCONNECTED";
        return new GDriveStatusDto(
                status.connected(),
                null,
                usedBytes,
                totalBytes,
                status.rootFolderId(),
                oauthStatus,
                gdriveChapterCount
        );
    }

    private static GDriveConfigDto toGDriveConfigDto(GoogleDriveOAuthService.ClientConfigSummary summary) {
        return new GDriveConfigDto(
                summary.hasClientId(),
                summary.hasClientSecret(),
                summary.clientIdMasked(),
                summary.redirectUri(),
                summary.rootFolderId(),
                summary.rootFolderName()
        );
    }

    public record DisconnectRequest(boolean restoreToLocal) {
    }

    public record GDriveStatusDto(
            boolean connected,
            String email,
            long usedBytes,
            long totalBytes,
            String rootFolderId,
            String oauthStatus,
            long gdriveChapterCount
    ) {
    }

    public record GDriveConfigDto(
            boolean hasClientId,
            boolean hasClientSecret,
            String clientIdMasked,
            String redirectUri,
            String rootFolderId,
            String rootFolderName
    ) {
    }

    public record GDriveConfigRequest(
            String clientId,
            String clientSecret,
            String redirectUri
    ) {
    }

    public record GDriveTestResultDto(
            boolean success,
            String message,
            long usedBytes,
            long totalBytes
    ) {
    }

    public record GDriveFolderSelectRequest(
            String folderId,
            String newFolderName
    ) {
    }

    public record CacheEvictRequest(String mode) {
    }

    public record DirEntryDto(String name, String path) {
    }

    public record FilesystemDirsResponse(
            String currentPath,
            String parentPath,
            String rootPath,
            List<DirEntryDto> directories
    ) {
    }
}
