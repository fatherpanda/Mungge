package com.fnthero.manhwacloud.ingest;

import com.fnthero.manhwacloud.cache.ChapterCacheResolver;
import com.fnthero.manhwacloud.config.AppProperties;
import com.fnthero.manhwacloud.domain.ChapterEntity;
import com.fnthero.manhwacloud.domain.ChapterCoverFileRepository;
import com.fnthero.manhwacloud.domain.IngestJobEntity;
import com.fnthero.manhwacloud.domain.LibraryEntity;
import com.fnthero.manhwacloud.domain.LibraryRepository;
import com.fnthero.manhwacloud.gdrive.GDriveEncryptedStorageProvider;
import com.fnthero.manhwacloud.storage.UploadMetadata;
import com.fnthero.manhwacloud.storage.UploadResult;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Synchronizes existing LOCAL chapters in a library to Google Drive (GDRIVE_ENC)
 * when cloud storage is enabled, promoting uploaded local archives into the read cache.
 */
@Service
public class LibraryCloudSyncService {

    private static final Logger log = LoggerFactory.getLogger(LibraryCloudSyncService.class);

    private final IngestPersistenceHelper persistence;
    private final LibraryRepository libraryRepository;
    private final GDriveEncryptedStorageProvider gdriveStorageProvider;
    private final ChapterCacheResolver chapterCacheResolver;
    private final AppProperties appProperties;
    private final ChapterCoverFileRepository coverFileRepository;
    private final ChapterCoverFileService coverFiles;
    private final Set<Long> syncingLibraries = ConcurrentHashMap.newKeySet();
    private final ExecutorService syncExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "manhwa-cloud-sync");
        t.setDaemon(true);
        return t;
    });

    public LibraryCloudSyncService(
            IngestPersistenceHelper persistence,
            LibraryRepository libraryRepository,
            GDriveEncryptedStorageProvider gdriveStorageProvider,
            ChapterCacheResolver chapterCacheResolver,
            AppProperties appProperties,
            ChapterCoverFileRepository coverFileRepository,
            ChapterCoverFileService coverFiles
    ) {
        this.persistence = persistence;
        this.libraryRepository = libraryRepository;
        this.gdriveStorageProvider = gdriveStorageProvider;
        this.chapterCacheResolver = chapterCacheResolver;
        this.appProperties = appProperties;
        this.coverFileRepository = coverFileRepository;
        this.coverFiles = coverFiles;
    }

    @PreDestroy
    public void shutdown() {
        syncExecutor.shutdownNow();
    }

    public void syncLibraryToGDriveAsync(long libraryId) {
        if (!syncingLibraries.add(libraryId)) {
            return;
        }
        try {
            syncExecutor.execute(() -> {
                try {
                    doSyncLibraryToGDrive(libraryId);
                } catch (Exception e) {
                    log.warn("Async cloud sync failed for library {}: {}", libraryId, e.getMessage());
                } finally {
                    syncingLibraries.remove(libraryId);
                }
            });
        } catch (RuntimeException e) {
            syncingLibraries.remove(libraryId);
            throw e;
        }
    }

    public int syncLibraryToGDrive(long libraryId) {
        if (!syncingLibraries.add(libraryId)) {
            return 0;
        }
        try {
            return doSyncLibraryToGDrive(libraryId);
        } finally {
            syncingLibraries.remove(libraryId);
        }
    }

    private int doSyncLibraryToGDrive(long libraryId) {
        Optional<LibraryEntity> libraryOpt = libraryRepository.findById(libraryId);
        if (libraryOpt.isEmpty()) {
            return 0;
        }
        LibraryEntity library = libraryOpt.get();
        if (!"GDRIVE_ENC".equalsIgnoreCase(library.getDefaultStorageType())) {
            return 0;
        }

        List<ChapterEntity> chapters = persistence.findChaptersByLibraryId(libraryId);
        Set<Long> pendingCovers = coverFileRepository.findPendingChapterIdsInLibrary(libraryId);
        int syncedCount = 0;
        Path localRoot = appProperties.localStorageDir().toAbsolutePath().normalize();

        for (ChapterEntity chapter : chapters) {
            boolean hasGdriveFileId = chapter.getGdriveFileId() != null && !chapter.getGdriveFileId().isBlank();
            if (pendingCovers.contains(chapter.getId())) {
                try {
                    coverFiles.syncToDrive(chapter.getId(), libraryId,
                            () -> persistence.resolveRelativeDirPathForChapter(library, chapter));
                } catch (IOException | RuntimeException e) {
                    log.warn("Cloud sync failed for cover of chapter {}: {}", chapter.getId(), e.getMessage());
                    continue;
                }
            }
            if ("GDRIVE_ENC".equalsIgnoreCase(chapter.getStorageType()) && hasGdriveFileId) {
                continue;
            }
            if (hasGdriveFileId) {
                persistence.switchChapterStorageTypeToGDrive(chapter.getId());
                syncedCount++;
                continue;
            }
            if (!"LOCAL".equalsIgnoreCase(chapter.getStorageType())) {
                continue;
            }
            if (chapter.getLocalPath() == null || chapter.getLocalPath().isBlank()) {
                log.warn("Skipping cloud sync for chapter {} ('{}'): localPath is missing",
                        chapter.getId(), chapter.getOriginalFilename());
                continue;
            }

            Path localFile = localRoot.resolve(chapter.getLocalPath()).normalize();
            if (!localFile.startsWith(localRoot) || localFile.equals(localRoot) || !Files.isRegularFile(localFile)) {
                log.warn("Skipping cloud sync for chapter {} ('{}'): local file not found at {}",
                        chapter.getId(), chapter.getOriginalFilename(), chapter.getLocalPath());
                continue;
            }

            if (gdriveStorageProvider.isCircuitOpen()) {
                log.warn("Google Drive Circuit Breaker is open; halting cloud sync for library {}", libraryId);
                break;
            }

            String plannedEncryptedName = UUID.randomUUID() + ".enc";
            IngestJobEntity job = persistence.createUploadingJob(
                    libraryId,
                    localFile.toString(),
                    chapter.getOriginalFilename(),
                    chapter.getOriginalChecksum(),
                    plannedEncryptedName
            );

            UploadResult uploadResult = null;
            try {
                String relativeDirPath = persistence.resolveRelativeDirPathForChapter(library, chapter);
                UploadMetadata metadata = new UploadMetadata(
                        libraryId,
                        chapter.getOriginalFilename(),
                        chapter.getOriginalChecksum(),
                        plannedEncryptedName,
                        plannedEncryptedName.getBytes(StandardCharsets.UTF_8),
                        relativeDirPath
                );
                uploadResult = gdriveStorageProvider.upload(localFile, metadata);
                persistence.markUploaded(job.getId(), uploadResult);
                persistence.commitCloudSyncedChapter(job.getId(), chapter.getId(), uploadResult);
                syncedCount++;
            } catch (Exception e) {
                if (uploadResult != null) {
                    try {
                        gdriveStorageProvider.delete(new com.fnthero.manhwacloud.storage.StorageLocation(
                                uploadResult.storageType(), null, uploadResult.gdriveFileId(), uploadResult.encryptedName(),
                                uploadResult.keyId(), null));
                    } catch (IOException | RuntimeException cleanupEx) {
                        log.warn("Could not remove an uncommitted cloud copy for chapter {}", chapter.getId(), cleanupEx);
                    }
                }
                persistence.markFailed(job.getId(), e.getMessage());
                log.warn("Cloud sync failed for chapter {} ('{}'): {}",
                        chapter.getId(), chapter.getOriginalFilename(), e.getMessage());
            }
        }

        if (syncedCount > 0) {
            log.info("Synced {} chapter(s) to Google Drive for library '{}' (id={})",
                    syncedCount, library.getName(), libraryId);
        }
        return syncedCount;
    }
}
