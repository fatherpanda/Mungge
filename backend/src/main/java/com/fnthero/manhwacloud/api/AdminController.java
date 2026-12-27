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
import com.fnthero.manhwacloud.domain.SeriesEntity;
import com.fnthero.manhwacloud.domain.SeriesRepository;
import com.fnthero.manhwacloud.domain.UserEntity;
import com.fnthero.manhwacloud.domain.UserRepository;
import com.fnthero.manhwacloud.gdrive.DriveFolderItem;
import com.fnthero.manhwacloud.gdrive.GoogleDriveOAuthService;
import com.fnthero.manhwacloud.ingest.IngestWorkerService;
import com.fnthero.manhwacloud.security.AuthController;
import com.fnthero.manhwacloud.security.AuthenticatedUser;
import com.fnthero.manhwacloud.security.UserAuthCache;
import com.fnthero.manhwacloud.security.UserPermissionService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.annotation.Transactional;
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

    private static final Logger log = LoggerFactory.getLogger(AdminController.class);

    private final GoogleDriveOAuthService oauthService;
    private final CacheEvictionScheduler cacheEvictionScheduler;
    private final IngestJobRepository ingestJobRepository;
    private final BackupHistoryRepository backupHistoryRepository;
    private final DatabaseBackupScheduler backupScheduler;
    private final UserRepository userRepository;
    private final ChapterRepository chapterRepository;
    private final LibraryRepository libraryRepository;
    private final SeriesRepository seriesRepository;
    private final ChapterCacheResolver cacheResolver;
    private final IngestWorkerService ingestWorkerService;
    private final PasswordEncoder passwordEncoder;
    private final AppProperties appProperties;
    private final UserAuthCache userAuthCache;
    private final UserPermissionService userPermissionService;
    private final JdbcTemplate jdbcTemplate;

    public AdminController(
            GoogleDriveOAuthService oauthService,
            CacheEvictionScheduler cacheEvictionScheduler,
            IngestJobRepository ingestJobRepository,
            BackupHistoryRepository backupHistoryRepository,
            DatabaseBackupScheduler backupScheduler,
            UserRepository userRepository,
            ChapterRepository chapterRepository,
            LibraryRepository libraryRepository,
            SeriesRepository seriesRepository,
            ChapterCacheResolver cacheResolver,
            IngestWorkerService ingestWorkerService,
            PasswordEncoder passwordEncoder,
            AppProperties appProperties,
            UserAuthCache userAuthCache,
            UserPermissionService userPermissionService,
            JdbcTemplate jdbcTemplate
    ) {
        this.oauthService = oauthService;
        this.cacheEvictionScheduler = cacheEvictionScheduler;
        this.ingestJobRepository = ingestJobRepository;
        this.backupHistoryRepository = backupHistoryRepository;
        this.backupScheduler = backupScheduler;
        this.userRepository = userRepository;
        this.chapterRepository = chapterRepository;
        this.libraryRepository = libraryRepository;
        this.seriesRepository = seriesRepository;
        this.cacheResolver = cacheResolver;
        this.ingestWorkerService = ingestWorkerService;
        this.passwordEncoder = passwordEncoder;
        this.appProperties = appProperties;
        this.userAuthCache = userAuthCache;
        this.userPermissionService = userPermissionService;
        this.jdbcTemplate = jdbcTemplate;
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
                    log.error("로컬 복원 중 오류 발생 (chapterId={}, title={})", ch.getId(), ch.getTitle(), e);
                    throw new ResponseStatusException(
                            HttpStatus.INTERNAL_SERVER_ERROR,
                            "로컬 복원 중 오류가 발생했습니다 (" + ch.getTitle() + ").",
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
            log.warn("Google Drive 폴더 목록 조회 불가: {}", e.getMessage());
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Google Drive가 연결되어 있지 않습니다.", e);
        } catch (Exception e) {
            log.error("Google Drive 폴더 목록 조회 실패", e);
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Google Drive 폴더 목록 조회에 실패했습니다.", e);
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
            log.warn("Google Drive 대상 폴더 설정 요청 오류: {}", e.getMessage());
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Google Drive 대상 폴더 요청이 올바르지 않습니다.", e);
        } catch (Exception e) {
            log.error("Google Drive 대상 폴더 설정 실패", e);
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Google Drive 대상 폴더 설정에 실패했습니다.", e);
        }
    }

    @GetMapping("/gdrive/auth-url")
    public Map<String, String> getGDriveAuthUrl() {
        try {
            GoogleDriveOAuthService.AuthorizationUrlResult result = oauthService.createAuthorizationUrl();
            return Map.of("url", result.authorizationUrl());
        } catch (IllegalStateException e) {
            log.warn("Google Drive 인증 URL 생성 불가: {}", e.getMessage());
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Google Drive OAuth 설정이 완료되지 않았습니다.", e);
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
            log.warn("Google Drive OAuth2 상태 검증 실패: {}", e.getMessage());
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "OAuth2 인증 상태 검증에 실패했습니다.", e);
        } catch (Exception e) {
            log.error("Google Drive OAuth2 callback failed", e);
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Google Drive 인증 처리에 실패했습니다.", e);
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
    public ResponseEntity<List<ApiDtos.IngestJobDto>> listIngestJobs(
            @RequestParam(defaultValue = "200") int limit,
            @RequestParam(defaultValue = "0") long offset
    ) {
        int clampedLimit = Math.max(1, Math.min(limit, 1000));
        long clampedOffset = Math.max(0L, offset);
        List<IngestJobEntity> fetched = ingestJobRepository.findPageOrderByCreatedAtDescIdDesc(
                clampedLimit + 1,
                clampedOffset
        );
        boolean hasMore = fetched.size() > clampedLimit;
        List<ApiDtos.IngestJobDto> jobs = (hasMore ? fetched.subList(0, clampedLimit) : fetched).stream()
                .map(ApiDtos.IngestJobDto::from)
                .toList();
        long totalCount = ingestJobRepository.count();
        return ResponseEntity.ok()
                .header("X-Total-Count", Long.toString(totalCount))
                .header("X-Has-More", Boolean.toString(hasMore))
                .body(jobs);
    }

    @PostMapping("/ingest/jobs/{id}/retry")
    public RetryIngestJobResponse retryIngestJob(@PathVariable long id) {
        IngestJobEntity job = ingestJobRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Ingest job not found: " + id));
        if (!"FAILED".equalsIgnoreCase(job.getStatus())) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "FAILED 상태의 작업만 재시도할 수 있습니다. 현재 상태: " + job.getStatus()
            );
        }
        String rawSourcePath = job.getSourcePath();
        if (rawSourcePath == null || rawSourcePath.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "원본 파일 경로가 비어 있습니다.");
        }
        Path sourcePath;
        try {
            sourcePath = Path.of(rawSourcePath).toAbsolutePath().normalize();
        } catch (InvalidPathException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "잘못된 원본 파일 경로입니다.", e);
        }
        if (!Files.exists(sourcePath) || !Files.isRegularFile(sourcePath)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "감시 폴더에 원본 파일이 존재하지 않습니다: " + rawSourcePath);
        }
        List<String> watchPaths = ingestWorkerService.getLibraryWatchPaths(job.getLibraryId());
        if (sourcePath.getParent() == null || !IngestWorkerService.isWatchedDirectory(sourcePath.getParent(), watchPaths)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "감시 폴더 밖의 파일은 재시도할 수 없습니다.");
        }
        try {
            IngestJobEntity result = ingestWorkerService.retryFailedJob(job.getLibraryId(), sourcePath);
            String message = switch (result.getStatus()) {
                case "DONE" -> "재수집을 완료했습니다.";
                case "SKIPPED_DUPLICATE" -> "동일 체크섬 파일이 이미 등록되어 중복 건너뛰기 처리되었습니다.";
                default -> "재수집을 시도했습니다. 상태: " + result.getStatus();
            };
            return new RetryIngestJobResponse(ApiDtos.IngestJobDto.from(result), result.getStatus(), message);
        } catch (IOException e) {
            log.warn("Retry failed for ingest job {}: {}", id, e.getMessage());
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "재수집에 실패했습니다: " + e.getMessage(), e);
        }
    }

    @GetMapping("/duplicates")
    public DuplicateGroupsResponse listDuplicates() {
        List<String> duplicateChecksums = jdbcTemplate.queryForList(
                """
                SELECT original_checksum
                FROM chapters
                WHERE original_checksum IS NOT NULL AND TRIM(original_checksum) != ''
                GROUP BY original_checksum
                HAVING COUNT(*) >= 2
                ORDER BY COUNT(*) DESC, original_checksum ASC
                """,
                String.class
        );
        if (duplicateChecksums.isEmpty()) {
            return new DuplicateGroupsResponse(List.of());
        }
        Map<Long, String> libraryNames = libraryRepository.findAll().stream()
                .collect(Collectors.toMap(LibraryEntity::getId, LibraryEntity::getName));
        Map<Long, String> seriesTitles = seriesRepository.findAll().stream()
                .collect(Collectors.toMap(SeriesEntity::getId, SeriesEntity::getTitle));
        Map<String, List<ChapterEntity>> chaptersByChecksum = chapterRepository.findAll().stream()
                .filter(ch -> ch.getOriginalChecksum() != null && !ch.getOriginalChecksum().isBlank())
                .collect(Collectors.groupingBy(ChapterEntity::getOriginalChecksum));

        List<DuplicateGroupDto> groups = new ArrayList<>();
        for (String checksum : duplicateChecksums) {
            List<ChapterEntity> chapters = chaptersByChecksum.getOrDefault(checksum, List.of()).stream()
                    .sorted(Comparator.comparing(ChapterEntity::getId))
                    .toList();
            if (chapters.size() < 2) {
                continue;
            }
            List<DuplicateChapterDto> chapterDtos = chapters.stream()
                    .map(ch -> new DuplicateChapterDto(
                            ch.getId(),
                            ch.getLibraryId(),
                            libraryNames.getOrDefault(ch.getLibraryId(), ""),
                            ch.getSeriesId(),
                            seriesTitles.getOrDefault(ch.getSeriesId(), ""),
                            ch.getTitle(),
                            ch.getOriginalFilename(),
                            ch.getStorageType()
                    ))
                    .toList();
            groups.add(new DuplicateGroupDto(checksum, chapterDtos.size(), chapterDtos));
        }
        return new DuplicateGroupsResponse(groups);
    }

    @PostMapping("/chapters/{id}/repair-extension")
    public RepairExtensionResponse repairChapterExtension(@PathVariable long id) {
        ChapterEntity chapter = chapterRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Chapter not found: " + id));
        if (!"LOCAL".equalsIgnoreCase(chapter.getStorageType())) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "LOCAL 저장소 파일만 확장자를 보정할 수 있습니다. 현재 저장소: " + chapter.getStorageType()
            );
        }
        Path currentPath = cacheResolver.resolveChapterFilePath(chapter);
        if (!Files.exists(currentPath) || !Files.isRegularFile(currentPath)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "로컬 원본 파일을 찾을 수 없습니다.");
        }
        DetectedArchive detected = detectArchiveFormat(currentPath);
        if (detected == null) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "지원되는 아카이브 매직 바이트(ZIP/RAR/7Z)를 감지하지 못했습니다."
            );
        }
        String currentFilename = chapter.getOriginalFilename() != null && !chapter.getOriginalFilename().isBlank()
                ? chapter.getOriginalFilename()
                : currentPath.getFileName().toString();
        boolean extMatches = matchesFormatExtension(currentFilename, detected.format());
        boolean formatMatches = detected.format().equalsIgnoreCase(chapter.getFileFormat());
        if (extMatches && formatMatches) {
            return new RepairExtensionResponse(false, detected.format(), currentFilename, "이미 올바른 확장자입니다.");
        }

        String repairedFilename = replaceExtension(currentFilename, detected.extension());
        String currentDiskName = currentPath.getFileName().toString();
        String repairedDiskName = replaceExtension(currentDiskName, detected.extension());
        Path targetPath = currentPath.resolveSibling(repairedDiskName);
        boolean moved = false;
        if (!targetPath.equals(currentPath)) {
            if (Files.exists(targetPath)) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "동일한 이름의 파일이 이미 존재합니다: " + repairedDiskName);
            }
            try {
                atomicMoveSameDir(currentPath, targetPath);
                moved = true;
            } catch (IOException e) {
                throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "파일 이름 변경에 실패했습니다: " + e.getMessage(), e);
            }
        }

        String previousLocalPath = chapter.getLocalPath();
        String nextLocalPath = replaceStoredPathFilename(previousLocalPath, targetPath, repairedDiskName);

        try {
            chapter.setLocalPath(nextLocalPath);
            chapter.setOriginalFilename(repairedFilename);
            chapter.setFileFormat(detected.format());
            chapterRepository.save(chapter);
        } catch (RuntimeException e) {
            if (moved) {
                try {
                    atomicMoveSameDir(targetPath, currentPath);
                } catch (IOException rollbackError) {
                    e.addSuppressed(rollbackError);
                }
            }
            throw e;
        }
        return new RepairExtensionResponse(
                true,
                detected.format(),
                repairedFilename,
                "확장자를 " + detected.format() + "(" + detected.extension() + ")로 보정했습니다."
        );
    }

    private static DetectedArchive detectArchiveFormat(Path file) {
        byte[] header = new byte[8];
        int read;
        try (InputStream in = Files.newInputStream(file)) {
            read = in.readNBytes(header, 0, header.length);
        } catch (IOException e) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "파일 헤더를 읽지 못했습니다.", e);
        }
        if (read >= 4 && header[0] == 0x50 && header[1] == 0x4B
                && ((header[2] == 0x03 && header[3] == 0x04)
                || (header[2] == 0x05 && header[3] == 0x06)
                || (header[2] == 0x07 && header[3] == 0x08))) {
            return new DetectedArchive("CBZ", ".cbz");
        }
        if (read >= 7 && header[0] == 0x52 && header[1] == 0x61 && header[2] == 0x72 && header[3] == 0x21
                && header[4] == 0x1A && header[5] == 0x07
                && (header[6] == 0x00 || (read >= 8 && header[6] == 0x01 && header[7] == 0x00))) {
            return new DetectedArchive("CBR", ".cbr");
        }
        if (read >= 6 && header[0] == 0x37 && header[1] == 0x7A && header[2] == (byte) 0xBC
                && header[3] == (byte) 0xAF && header[4] == 0x27 && header[5] == 0x1C) {
            return new DetectedArchive("CB7", ".cb7");
        }
        return null;
    }

    private static boolean matchesFormatExtension(String filename, String format) {
        String lower = filename.toLowerCase(Locale.ROOT);
        return switch (format) {
            case "CBZ" -> lower.endsWith(".cbz") || lower.endsWith(".zip");
            case "CBR" -> lower.endsWith(".cbr") || lower.endsWith(".rar");
            case "CB7" -> lower.endsWith(".cb7") || lower.endsWith(".7z");
            default -> false;
        };
    }

    private static String replaceExtension(String filename, String newExt) {
        int dot = filename.lastIndexOf('.');
        String base = dot > 0 ? filename.substring(0, dot) : filename;
        return base + newExt;
    }

    private static String replaceStoredPathFilename(String storedPath, Path targetPath, String newDiskName) {
        if (storedPath == null || storedPath.isBlank()) {
            return targetPath.toString();
        }
        Path parsed = Path.of(storedPath);
        if (parsed.isAbsolute()) {
            return targetPath.toString();
        }
        Path parent = parsed.getParent();
        return parent != null ? parent.resolve(newDiskName).toString() : newDiskName;
    }

    private static void atomicMoveSameDir(Path source, Path target) throws IOException {
        try {
            Files.move(source, target, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(source, target);
        }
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
    @Transactional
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
        user.setLibraryAccessMode(accessMode(request.libraryAccessMode()));
        UserEntity saved = userRepository.save(user);
        replaceLibraries(saved.getId(), saved.getLibraryAccessMode(), request.libraryIds());
        if ("USER".equalsIgnoreCase(saved.getRole())) {
            userPermissionService.grantDefaultPermissions(saved.getId());
        }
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
                if ("ADMIN".equalsIgnoreCase(user.getRole()) && !"ADMIN".equalsIgnoreCase(nextRole)) {
                    long adminCount = userRepository.countByRole("ADMIN");
                    if (adminCount <= 1) {
                        throw new ResponseStatusException(
                                HttpStatus.BAD_REQUEST,
                                "마지막 관리자 계정은 일반 사용자로 강등할 수 없습니다."
                        );
                    }
                }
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
            if (request.newPassword().length() < 6) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "비밀번호는 6자 이상이어야 합니다.");
            }
            user.setPasswordHash(passwordEncoder.encode(request.newPassword()));
            invalidateSessions = true;
        }
        if (invalidateSessions) {
            user.setTokenVersion(user.getTokenVersion() + 1);
        }
        UserEntity saved = userRepository.save(user);
        userAuthCache.invalidate(id);
        return AuthController.UserDto.from(saved);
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
        userAuthCache.invalidate(id);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/users/{id}/library-access")
    @Transactional(readOnly = true)
    public UserLibraryAccessResponse getUserLibraryAccess(@PathVariable long id) {
        UserEntity user = userRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "User not found: " + id));
        List<Long> libraryIds = jdbcTemplate.queryForList(
                "SELECT library_id FROM user_library_access WHERE user_id = ? ORDER BY library_id ASC",
                Long.class,
                id
        );
        return new UserLibraryAccessResponse(user.getLibraryAccessMode(), libraryIds);
    }

    @PutMapping("/users/{id}/library-access")
    @Transactional
    public UserLibraryAccessResponse updateUserLibraryAccess(
            @PathVariable long id,
            @RequestBody(required = false) UserLibraryAccessRequest request
    ) {
        if (!userRepository.existsById(id)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "User not found: " + id);
        }
        if (request == null || request.mode() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose ALL or SELECTED");
        }
        String mode = accessMode(request.mode());
        jdbcTemplate.update("UPDATE users SET library_access_mode = ? WHERE id = ?", mode, id);
        List<Long> ids = replaceLibraries(id, mode, request.libraryIds());
        userAuthCache.invalidate(id);
        return new UserLibraryAccessResponse(mode, ids);
    }

    private static String accessMode(String mode) {
        if (mode == null || "SELECTED".equals(mode)) {
            return "SELECTED";
        }
        if ("ALL".equals(mode)) {
            return mode;
        }
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose ALL or SELECTED");
    }

    private List<Long> replaceLibraries(long id, String mode, List<Long> ids) {
        Set<Long> distinctIds = new LinkedHashSet<>();
        if ("SELECTED".equals(mode) && ids != null) {
            for (Long libraryId : ids) {
                if (libraryId == null || !libraryRepository.existsById(libraryId)) {
                    throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Library not found: " + libraryId);
                }
                distinctIds.add(libraryId);
            }
        }
        List<Long> sortedIds = new ArrayList<>(distinctIds);
        sortedIds.sort(Long::compareTo);
        jdbcTemplate.update("DELETE FROM user_library_access WHERE user_id = ?", id);
        for (Long libraryId : sortedIds) {
            jdbcTemplate.update(
                    "INSERT INTO user_library_access (user_id, library_id) VALUES (?, ?)",
                    id,
                    libraryId
            );
        }
        return sortedIds;
    }

    @GetMapping("/users/{id}/permissions")
    public UserPermissionsResponse getUserPermissions(@PathVariable long id) {
        return new UserPermissionsResponse(userPermissionService.getPermissionNames(id));
    }

    @PutMapping("/users/{id}/permissions")
    @Transactional
    public UserPermissionsResponse updateUserPermissions(
            @PathVariable long id,
            @RequestBody(required = false) UserPermissionsRequest request
    ) {
        List<String> requested = request != null ? request.permissions() : List.of();
        return new UserPermissionsResponse(userPermissionService.replacePermissions(id, requested));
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
            @NotBlank @Size(min = 6, max = 128) String password,
            String role,
            String maxAgeRating,
            String libraryAccessMode,
            List<Long> libraryIds
    ) {
    }

    public record UpdateUserRequest(
            String role,
            String maxAgeRating,
            String newPassword
    ) {
    }

    public record UserLibraryAccessRequest(String mode, List<Long> libraryIds) {
    }

    public record UserLibraryAccessResponse(String mode, List<Long> libraryIds) {
    }

    public record UserPermissionsRequest(List<String> permissions) {
    }

    public record UserPermissionsResponse(List<String> permissions) {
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

    private record DetectedArchive(String format, String extension) {
    }

    public record RetryIngestJobResponse(
            ApiDtos.IngestJobDto job,
            String status,
            String message
    ) {
    }

    public record DuplicateChapterDto(
            long id,
            long libraryId,
            String libraryName,
            long seriesId,
            String seriesTitle,
            String title,
            String filename,
            String storageType
    ) {
    }

    public record DuplicateGroupDto(
            String checksum,
            int count,
            List<DuplicateChapterDto> chapters
    ) {
    }

    public record DuplicateGroupsResponse(List<DuplicateGroupDto> groups) {
    }

    public record RepairExtensionResponse(
            boolean changed,
            String fileFormat,
            String filename,
            String message
    ) {
    }
}
