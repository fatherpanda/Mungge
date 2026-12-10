package com.fnthero.manhwacloud.api;

import com.fnthero.manhwacloud.cache.ChapterCacheResolver;
import com.fnthero.manhwacloud.cache.PageThumbnailService;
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
import com.fnthero.manhwacloud.storage.StorageLocation;
import com.fnthero.manhwacloud.storage.StorageProviderRegistry;
import com.fnthero.manhwacloud.storage.StorageType;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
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
            PageThumbnailService pageThumbnails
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
    }

    @GetMapping
    public List<ApiDtos.LibraryDto> listLibraries() {
        return libraryRepository.findAll().stream()
                .sorted(Comparator.comparing(LibraryEntity::getId))
                .map(lib -> ApiDtos.LibraryDto.from(
                        lib,
                        seriesRepository.countByLibraryId(lib.getId()),
                        resolveFolderPaths(lib)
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
        List<String> watchPaths = request.watchPaths() == null
                ? (library == null ? List.of() : resolveFolderPaths(library))
                : request.watchPaths().stream().filter(path -> path != null && !path.isBlank())
                        .map(String::trim).distinct().toList();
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
        if ("GDRIVE_ENC".equalsIgnoreCase(library.getDefaultStorageType())) {
            libraryCloudSyncService.syncLibraryToGDriveAsync(library.getId());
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
        if (!folderPaths.isEmpty()) {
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

    private static List<String> normalizeRequestPaths(LibraryUpsertRequest request) {
        LinkedHashSet<String> unique = new LinkedHashSet<>();
        if (request.watchPaths() != null) {
            for (String p : request.watchPaths()) {
                if (p != null && !p.isBlank()) {
                    unique.add(p.trim());
                }
            }
        } else if (request.watchPath() != null && !request.watchPath().isBlank()) {
            unique.add(request.watchPath().trim());
        }
        return List.copyOf(unique);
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
