package com.fnthero.manhwacloud.api;

import com.fnthero.manhwacloud.cache.ChapterCacheResolver;
import com.fnthero.manhwacloud.cache.PageThumbnailService;
import com.fnthero.manhwacloud.config.AppProperties;
import com.fnthero.manhwacloud.domain.ChapterEntity;
import com.fnthero.manhwacloud.domain.ChapterRepository;
import com.fnthero.manhwacloud.domain.LibraryEntity;
import com.fnthero.manhwacloud.domain.LibraryFolderEntity;
import com.fnthero.manhwacloud.domain.LibraryFolderRepository;
import com.fnthero.manhwacloud.domain.LibraryRepository;
import com.fnthero.manhwacloud.domain.SeriesRepository;
import com.fnthero.manhwacloud.ingest.IngestWorkerService;
import com.fnthero.manhwacloud.ingest.LibraryScanReport;
import com.fnthero.manhwacloud.ingest.LibraryCloudSyncService;
import com.fnthero.manhwacloud.reader.ReaderSettingsResolver;
import com.fnthero.manhwacloud.security.AuthenticatedUser;
import com.fnthero.manhwacloud.security.ContentAccessService;
import com.fnthero.manhwacloud.storage.StorageLocation;
import com.fnthero.manhwacloud.storage.StorageProviderRegistry;
import com.fnthero.manhwacloud.storage.StorageType;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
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
@RequestMapping("/api/libraries")
public class LibraryController {

    private final LibraryRepository libraryRepository;
    private final LibraryFolderRepository libraryFolderRepository;
    private final SeriesRepository seriesRepository;
    private final ChapterRepository chapterRepository;
    private final ReaderSettingsResolver readerSettingsResolver;
    private final IngestWorkerService ingestWorkerService;
    private final LibraryCloudSyncService libraryCloudSyncService;
    private final ChapterCacheResolver cacheResolver;
    private final StorageProviderRegistry storageProviderRegistry;
    private final PageThumbnailService pageThumbnails;
    private final AppProperties appProperties;
    private final ContentAccessService contentAccessService;

    public LibraryController(
            LibraryRepository libraryRepository,
            LibraryFolderRepository libraryFolderRepository,
            SeriesRepository seriesRepository,
            ChapterRepository chapterRepository,
            ReaderSettingsResolver readerSettingsResolver,
            IngestWorkerService ingestWorkerService,
            LibraryCloudSyncService libraryCloudSyncService,
            ChapterCacheResolver cacheResolver,
            StorageProviderRegistry storageProviderRegistry,
            PageThumbnailService pageThumbnails,
            AppProperties appProperties,
            ContentAccessService contentAccessService
    ) {
        this.libraryRepository = libraryRepository;
        this.libraryFolderRepository = libraryFolderRepository;
        this.seriesRepository = seriesRepository;
        this.chapterRepository = chapterRepository;
        this.readerSettingsResolver = readerSettingsResolver;
        this.ingestWorkerService = ingestWorkerService;
        this.libraryCloudSyncService = libraryCloudSyncService;
        this.cacheResolver = cacheResolver;
        this.storageProviderRegistry = storageProviderRegistry;
        this.pageThumbnails = pageThumbnails;
        this.appProperties = appProperties;
        this.contentAccessService = contentAccessService;
    }

    @GetMapping
    public List<ApiDtos.LibraryDto> listLibraries(Authentication authentication) {
        ContentAccessService.AccessContext access = contentAccessService.resolveContext(authentication);
        List<LibraryEntity> libraries = libraryRepository.findAll().stream()
                .filter(lib -> access.canAccessLibrary(lib.getId()))
                .sorted(Comparator.comparing(LibraryEntity::getId))
                .toList();
        if (libraries.isEmpty()) {
            return List.of();
        }
        Map<Long, Long> seriesCountByLibrary = new HashMap<>();
        for (SeriesRepository.LibrarySeriesCount row : seriesRepository.countSeriesGroupedByLibraryId()) {
            if (row.getLibraryId() != null) {
                seriesCountByLibrary.put(row.getLibraryId(), row.getCount());
            }
        }
        List<Long> libraryIds = libraries.stream().map(LibraryEntity::getId).toList();
        Map<Long, List<String>> foldersByLibrary = new HashMap<>();
        for (LibraryFolderEntity folder : libraryFolderRepository.findByLibraryIdInOrderByIdAsc(libraryIds)) {
            if (folder.getPath() != null && !folder.getPath().isBlank()) {
                foldersByLibrary.computeIfAbsent(folder.getLibraryId(), k -> new ArrayList<>()).add(folder.getPath());
            }
        }
        return libraries.stream()
                .map(lib -> ApiDtos.LibraryDto.from(
                        lib,
                        seriesCountByLibrary.getOrDefault(lib.getId(), 0L),
                        resolveFolderPaths(lib, foldersByLibrary.get(lib.getId())),
                        access.admin()
                ))
                .toList();
    }

    @PostMapping
    @Transactional
    public ResponseEntity<ApiDtos.LibraryDto> createLibrary(
            @Valid @RequestBody LibraryUpsertRequest request,
            Authentication authentication
    ) {
        requireAdmin(authentication);
        String trimmedName = request.name().trim();
        if (libraryRepository.findByName(trimmedName).isPresent()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Library name already exists: " + trimmedName);
        }

        List<String> resolvedPaths = normalizeRequestPaths(request);
        LibraryEntity entity = new LibraryEntity();
        applyFields(entity, request, trimmedName, resolvedPaths);
        LibraryEntity saved = libraryRepository.save(entity);
        syncLibraryFolders(saved.getId(), resolvedPaths);
        applyDefaultReaderSettingsIfPresent(saved.getId(), request);
        triggerCloudSyncIfEnabled(saved);

        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiDtos.LibraryDto.from(saved, 0L, resolvedPaths));
    }

    @PutMapping("/{id}")
    @Transactional
    public ApiDtos.LibraryDto updateLibrary(
            @PathVariable long id,
            @Valid @RequestBody LibraryUpsertRequest request,
            Authentication authentication
    ) {
        requireAdmin(authentication);
        LibraryEntity entity = libraryRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Library not found: " + id));

        String trimmedName = request.name().trim();
        libraryRepository.findByName(trimmedName)
                .filter(existing -> !existing.getId().equals(id))
                .ifPresent(existing -> {
                    throw new ResponseStatusException(HttpStatus.CONFLICT, "Library name already exists: " + trimmedName);
                });

        boolean previouslyDeleteSource = entity.isDeleteSourceAfterIngest();
        List<String> resolvedPaths = normalizeRequestPaths(request);
        applyFields(entity, request, trimmedName, resolvedPaths);
        LibraryEntity saved = libraryRepository.save(entity);
        syncLibraryFolders(saved.getId(), resolvedPaths);
        applyDefaultReaderSettingsIfPresent(saved.getId(), request);
        triggerCloudSyncIfEnabled(saved);
        if (!previouslyDeleteSource && saved.isDeleteSourceAfterIngest()) {
            triggerWatchSourceCleanupAfterCommit(saved.getId());
        }

        return ApiDtos.LibraryDto.from(saved, seriesRepository.countByLibraryId(saved.getId()), resolvedPaths);
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> deleteLibrary(
            @PathVariable long id,
            @RequestParam(defaultValue = "false") boolean deleteRemote,
            Authentication authentication
    ) {
        requireAdmin(authentication);
        LibraryEntity entity = libraryRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Library not found: " + id));
        for (ChapterEntity ch : chapterRepository.findByLibraryIdOrderByIdAsc(id)) {
            if ("LOCAL".equalsIgnoreCase(ch.getStorageType()) || ch.isCached()) {
                try {
                    Path localFile = cacheResolver.resolveChapterFilePath(ch);
                    cacheResolver.removeCachedCoverFiles(localFile);
                    Files.deleteIfExists(localFile);
                } catch (IOException ignored) {
                    // Best-effort local cleanup
                }
            }
            if (deleteRemote && "GDRIVE_ENC".equalsIgnoreCase(ch.getStorageType())
                    && ch.getGdriveFileId() != null && !ch.getGdriveFileId().isBlank()) {
                try {
                    storageProviderRegistry.getProvider(StorageType.GDRIVE_ENC).delete(new StorageLocation(
                            StorageType.GDRIVE_ENC, null, ch.getGdriveFileId(), ch.getEncryptedName(), ch.getKeyId(), null
                    ));
                } catch (Exception ignored) {
                    // Best-effort remote cleanup
                }
            }
            pageThumbnails.deleteChapterPreviews(ch.getId(), deleteRemote);
            cacheResolver.deleteCoverFiles(ch.getId(), deleteRemote);
        }
        libraryRepository.delete(entity);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{id}/scan")
    public LibraryScanReport scanLibrary(
            @PathVariable long id,
            Authentication authentication
    ) {
        requireAdmin(authentication);
        if (!libraryRepository.existsById(id)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Library not found: " + id);
        }
        return ingestWorkerService.scanLibraryWithReport(id);
    }

    @PostMapping("/source-cleanup-preview")
    public List<IngestWorkerService.CleanupTarget> previewSourceCleanup(
            @RequestBody SourceCleanupPreviewRequest request,
            Authentication authentication
    ) {
        requireAdmin(authentication);
        LibraryEntity library = request.libraryId() == null ? null : libraryRepository.findById(request.libraryId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Library not found: " + request.libraryId()));
        List<String> rawWatchPaths = request.watchPaths() == null
                ? (library == null ? List.of() : resolveFolderPaths(library))
                : request.watchPaths().stream().filter(path -> path != null && !path.isBlank())
                        .map(String::trim).distinct().toList();
        List<String> watchPaths = rawWatchPaths.stream()
                .map(this::validateWatchPath)
                .distinct()
                .toList();
        try {
            return ingestWorkerService.previewWatchCleanup(request.libraryId(), watchPaths);
        } catch (IOException | IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Could not read cleanup targets", e);
        }
    }

    public record SourceCleanupPreviewRequest(Long libraryId, List<String> watchPaths) {}

    @PostMapping("/{id}/sync-cloud")
    public Map<String, Object> syncLibraryCloud(
            @PathVariable long id,
            Authentication authentication
    ) {
        requireAdmin(authentication);
        LibraryEntity library = libraryRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Library not found: " + id));
        if (!"GDRIVE_ENC".equalsIgnoreCase(library.getDefaultStorageType())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Library defaultStorageType is not GDRIVE_ENC");
        }
        libraryCloudSyncService.syncLibraryToGDriveAsync(id);
        return Map.of("libraryId", id, "status", "SYNC_STARTED");
    }

    private void triggerCloudSyncIfEnabled(LibraryEntity library) {
        if (!"GDRIVE_ENC".equalsIgnoreCase(library.getDefaultStorageType())) {
            return;
        }
        long libraryId = library.getId();
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    libraryCloudSyncService.syncLibraryToGDriveAsync(libraryId);
                }
            });
        } else {
            libraryCloudSyncService.syncLibraryToGDriveAsync(libraryId);
        }
    }

    private void triggerWatchSourceCleanupAfterCommit(long libraryId) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    ingestWorkerService.cleanupIngestedWatchSourcesAsync(libraryId);
                }
            });
        } else {
            ingestWorkerService.cleanupIngestedWatchSourcesAsync(libraryId);
        }
    }

    private void applyFields(
            LibraryEntity entity,
            LibraryUpsertRequest request,
            String trimmedName,
            List<String> resolvedPaths
    ) {
        entity.setName(trimmedName);
        entity.setType(request.type().trim().toUpperCase());
        entity.setGroupingMode(request.groupingMode().trim().toUpperCase());
        entity.setDefaultStorageType(request.defaultStorageType().trim().toUpperCase());
        entity.setWatchPath(resolvedPaths.isEmpty() ? null : resolvedPaths.get(0));
        entity.setDeleteSourceAfterIngest(request.deleteSourceAfterIngest());
    }

    private List<String> resolveFolderPaths(LibraryEntity lib) {
        List<String> folderPaths = libraryFolderRepository.findByLibraryIdOrderByIdAsc(lib.getId()).stream()
                .map(LibraryFolderEntity::getPath)
                .filter(p -> p != null && !p.isBlank())
                .toList();
        return resolveFolderPaths(lib, folderPaths);
    }

    private List<String> resolveFolderPaths(LibraryEntity lib, List<String> folderPaths) {
        if (folderPaths != null && !folderPaths.isEmpty()) {
            return folderPaths;
        }
        if (lib.getWatchPath() != null && !lib.getWatchPath().isBlank()) {
            return List.of(lib.getWatchPath().trim());
        }
        return List.of();
    }

    private void syncLibraryFolders(long libraryId, List<String> resolvedPaths) {
        libraryFolderRepository.deleteByLibraryId(libraryId);
        libraryFolderRepository.flush();
        if (resolvedPaths.isEmpty()) {
            return;
        }
        List<LibraryFolderEntity> entities = new ArrayList<>(resolvedPaths.size());
        for (String path : resolvedPaths) {
            LibraryFolderEntity folder = new LibraryFolderEntity();
            folder.setLibraryId(libraryId);
            folder.setPath(path);
            entities.add(folder);
        }
        libraryFolderRepository.saveAll(entities);
    }

    private List<String> normalizeRequestPaths(LibraryUpsertRequest request) {
        LinkedHashSet<String> unique = new LinkedHashSet<>();
        if (request.watchPaths() != null) {
            for (String p : request.watchPaths()) {
                if (p != null && !p.isBlank()) {
                    unique.add(validateWatchPath(p));
                }
            }
        } else if (request.watchPath() != null && !request.watchPath().isBlank()) {
            unique.add(validateWatchPath(request.watchPath()));
        }
        return List.copyOf(unique);
    }

    private String validateWatchPath(String rawPath) {
        Path rootPath = appProperties.basePath();
        Path realRoot;
        try {
            realRoot = Files.exists(rootPath) ? rootPath.toRealPath() : rootPath;
        } catch (IOException e) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "루트 디렉터리 확인 실패", e);
        }

        Path parsed;
        try {
            parsed = Path.of(rawPath.trim());
        } catch (InvalidPathException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "잘못된 경로 형식입니다.", e);
        }

        Path targetPath = parsed.isAbsolute()
                ? parsed.normalize()
                : rootPath.resolve(parsed).normalize();

        if (!targetPath.startsWith(rootPath)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "허용되지 않은 경로입니다.");
        }

        try {
            if (Files.exists(targetPath)) {
                Path realTarget = targetPath.toRealPath();
                if (!realTarget.startsWith(realRoot)) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "허용되지 않은 경로입니다.");
                }
            } else {
                if (Files.isSymbolicLink(targetPath)) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "허용되지 않은 경로입니다.");
                }
                Path probe = targetPath.getParent();
                while (probe != null && !Files.exists(probe)) {
                    if (Files.isSymbolicLink(probe)) {
                        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "허용되지 않은 경로입니다.");
                    }
                    probe = probe.getParent();
                }
                if (probe == null) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "허용되지 않은 경로입니다.");
                }
                Path realAncestor = probe.toRealPath();
                if (!realAncestor.startsWith(realRoot)) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "허용되지 않은 경로입니다.");
                }
            }
        } catch (IOException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "경로 접근에 실패했습니다.", e);
        }

        return targetPath.toString();
    }

    private void applyDefaultReaderSettingsIfPresent(long libraryId, LibraryUpsertRequest request) {
        if (request.defaultReadDirection() != null
                || request.defaultPageSize() != null
                || request.defaultFirstPageSingle() != null) {
            readerSettingsResolver.upsert(
                    "LIBRARY",
                    libraryId,
                    ReaderSettingsResolver.SHARED_USER_ID,
                    request.defaultReadDirection(),
                    request.defaultPageSize(),
                    request.defaultFirstPageSingle(),
                    null,
                    null,
                    false,
                    null,
                    false,
                    null
            );
        }
    }

    private static void requireAdmin(Authentication authentication) {
        if (authentication == null || !(authentication.getPrincipal() instanceof AuthenticatedUser user)) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Authentication required");
        }
        if (!user.isAdmin()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Administrator role required");
        }
    }

    public record LibraryUpsertRequest(
            @NotBlank String name,
            @NotBlank String type,
            @NotBlank String groupingMode,
            @NotBlank String defaultStorageType,
            String watchPath,
            List<String> watchPaths,
            boolean deleteSourceAfterIngest,
            String defaultReadDirection,
            Integer defaultPageSize,
            Boolean defaultFirstPageSingle
    ) {
    }
}
