package com.fnthero.manhwacloud.backup;

import com.fnthero.manhwacloud.config.AppProperties;
import com.fnthero.manhwacloud.crypto.StreamingCryptoService;
import com.fnthero.manhwacloud.domain.BackupHistoryEntity;
import com.fnthero.manhwacloud.domain.BackupHistoryRepository;
import com.fnthero.manhwacloud.domain.OAuthTokenEntity;
import com.fnthero.manhwacloud.gdrive.DriveFolderItem;
import com.fnthero.manhwacloud.gdrive.GoogleDriveClient;
import com.fnthero.manhwacloud.gdrive.GoogleDriveOAuthService;
import com.fnthero.manhwacloud.sse.SseEventPublisher;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileStore;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.locks.ReentrantLock;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/**
 * DR automated SQLite backup scheduler:
 * 1) Checks usable disk space
 * 2) Runs SQLite online snapshot `VACUUM INTO`
 * 3) Encrypts snapshot via Tink StreamingAead and deletes plaintext snapshot
 * 4) Uploads to Google Drive `_backups/` if connected
 * 5) Retains latest 14 local encrypted backups, records `backup_history`, and runs `PRAGMA wal_checkpoint(TRUNCATE)`
 */
@Service
public class DatabaseBackupScheduler {

    private static final Logger log = LoggerFactory.getLogger(DatabaseBackupScheduler.class);

    public static final byte[] BACKUP_AAD = "manhwa-cloud-sqlite-backup-v1".getBytes(StandardCharsets.UTF_8);
    private static final int LOCAL_RETENTION_COUNT = 14;
    private static final int REMOTE_RETENTION_COUNT = 30;
    private static final int MAX_REMOTE_UPLOAD_ATTEMPTS = 3;
    private static final long REMOTE_UPLOAD_BASE_BACKOFF_MS = 1000L;
    private static final long MIN_BACKUP_FREE_BYTES = 100L * 1024 * 1024; // 100MB safety margin
    private static final DateTimeFormatter TS_FORMAT =
            DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss").withZone(ZoneOffset.UTC);

    private final JdbcTemplate jdbcTemplate;
    private final AppProperties appProperties;
    private final StreamingCryptoService cryptoService;
    private final BackupHistoryRepository backupHistoryRepository;
    private final GoogleDriveOAuthService oauthService;
    private final GoogleDriveClient driveClient;
    private final SseEventPublisher sseEventPublisher;
    private final ReentrantLock backupLock = new ReentrantLock();

    public DatabaseBackupScheduler(
            JdbcTemplate jdbcTemplate,
            AppProperties appProperties,
            StreamingCryptoService cryptoService,
            BackupHistoryRepository backupHistoryRepository,
            GoogleDriveOAuthService oauthService,
            GoogleDriveClient driveClient,
            SseEventPublisher sseEventPublisher
    ) {
        this.jdbcTemplate = jdbcTemplate;
        this.appProperties = appProperties;
        this.cryptoService = cryptoService;
        this.backupHistoryRepository = backupHistoryRepository;
        this.oauthService = oauthService;
        this.driveClient = driveClient;
        this.sseEventPublisher = sseEventPublisher;
    }

    @Scheduled(cron = "0 0 3 * * *")
    public void scheduledBackup() {
        if (!backupLock.tryLock()) {
            log.info("Skipping scheduled backup: another backup is already running");
            return;
        }
        try {
            runBackupLocked();
        } finally {
            backupLock.unlock();
        }
    }

    public BackupHistoryEntity runBackupNow() {
        if (!backupLock.tryLock()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "이미 백업이 진행 중입니다.");
        }
        try {
            return runBackupLocked();
        } finally {
            backupLock.unlock();
        }
    }

    private BackupHistoryEntity runBackupLocked() {
        Path backupsDir = appProperties.backupsDir();
        String baseName = "manhwa_" + TS_FORMAT.format(Instant.now()) + "_"
                + UUID.randomUUID().toString().substring(0, 8);
        Path plainSnapshot = backupsDir.resolve(baseName + ".db");
        Path encryptedSnapshot = backupsDir.resolve(baseName + ".db.enc");

        BackupHistoryEntity history = new BackupHistoryEntity();
        history.setFilename(encryptedSnapshot.getFileName().toString());

        try {
            Files.createDirectories(backupsDir);
            ensureSufficientDiskSpace(backupsDir);

            // 1. Consistent online SQLite snapshot
            String escapedPath = plainSnapshot.toAbsolutePath().normalize().toString().replace("'", "''");
            jdbcTemplate.execute("VACUUM INTO '" + escapedPath + "'");

            // 2. Encrypt snapshot with Tink StreamingAead
            cryptoService.encryptFile(plainSnapshot, encryptedSnapshot, BACKUP_AAD);
            long encSize = Files.size(encryptedSnapshot);
            history.setFileSize(encSize);

            // 3. Upload to Google Drive `_backups/` with exponential backoff retry (max 3 attempts)
            if (oauthService.isConnected()) {
                Optional<OAuthTokenEntity> tokenMeta = oauthService.getStoredTokenMetadata();
                if (tokenMeta.isPresent()) {
                    String backupFolderId = tokenMeta.get().getBackupFolderId();
                    String gdriveId = uploadRemoteBackupWithRetry(encryptedSnapshot, backupFolderId);
                    history.setGdriveFileId(gdriveId);
                    pruneOldRemoteBackups(backupFolderId);
                }
            }

            // 4. Prune old local encrypted backups beyond 14
            pruneOldLocalBackups(backupsDir);

            // 5. Truncate WAL log cleanly
            jdbcTemplate.query("PRAGMA wal_checkpoint(TRUNCATE)", rs -> {});

            history.setStatus("SUCCESS");
            BackupHistoryEntity saved = backupHistoryRepository.save(history);
            publishBackupCompleted(saved);
            return saved;
        } catch (Exception e) {
            log.error("SQLite backup failed", e);
            history.setStatus("FAILED");
            history.setErrorMessage(e.getMessage());
            BackupHistoryEntity saved = backupHistoryRepository.save(history);
            publishBackupCompleted(saved);
            return saved;
        } finally {
            try {
                Files.deleteIfExists(plainSnapshot);
            } catch (IOException ignored) {
                // Best-effort cleanup of plaintext snapshot
            }
        }
    }

    private String uploadRemoteBackupWithRetry(Path encryptedSnapshot, String backupFolderId)
            throws IOException, GeneralSecurityException {
        IOException lastIo = null;
        for (int attempt = 1; attempt <= MAX_REMOTE_UPLOAD_ATTEMPTS; attempt++) {
            try {
                String accessToken = oauthService.getValidAccessToken();
                return driveClient.uploadResumable(
                        accessToken,
                        encryptedSnapshot,
                        encryptedSnapshot.getFileName().toString(),
                        backupFolderId
                );
            } catch (IOException e) {
                lastIo = e;
                if (attempt >= MAX_REMOTE_UPLOAD_ATTEMPTS) {
                    throw e;
                }
                long delayMs = REMOTE_UPLOAD_BASE_BACKOFF_MS * (1L << (attempt - 1));
                log.warn("Google Drive backup upload attempt {}/{} failed; retrying in {} ms: {}",
                        attempt, MAX_REMOTE_UPLOAD_ATTEMPTS, delayMs, e.getMessage());
                try {
                    Thread.sleep(delayMs);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    throw new IOException("Backup upload retry interrupted", ie);
                }
            }
        }
        throw lastIo != null ? lastIo : new IOException("Google Drive backup upload failed");
    }

    private void pruneOldRemoteBackups(String backupFolderId) {
        if (backupFolderId == null || backupFolderId.isBlank()) {
            return;
        }
        try {
            String accessToken = oauthService.getValidAccessToken();
            List<DriveFolderItem> remoteBackups = driveClient.listFilesInFolder(accessToken, backupFolderId).stream()
                    .filter(item -> item.name() != null && item.name().endsWith(".db.enc"))
                    .sorted(Comparator.comparing(DriveFolderItem::name).reversed())
                    .toList();
            for (int i = REMOTE_RETENTION_COUNT; i < remoteBackups.size(); i++) {
                DriveFolderItem stale = remoteBackups.get(i);
                try {
                    driveClient.deleteFile(accessToken, stale.id());
                } catch (IOException e) {
                    log.warn("Failed to prune stale remote backup {} ({}): {}",
                            stale.name(), stale.id(), e.getMessage());
                }
            }
        } catch (Exception e) {
            log.warn("Failed to evaluate remote backup retention policy: {}", e.getMessage());
        }
    }

    public void restoreBackup(Path encryptedBackup, Path targetDbPath) throws IOException, GeneralSecurityException {
        cryptoService.decryptFile(encryptedBackup, targetDbPath, BACKUP_AAD);
    }

    private void publishBackupCompleted(BackupHistoryEntity saved) {
        try {
            Map<String, Object> summary = new LinkedHashMap<>();
            summary.put("id", saved.getId());
            summary.put("filename", saved.getFilename());
            summary.put("fileSize", saved.getFileSize());
            summary.put("status", saved.getStatus());
            summary.put("gdriveFileId", saved.getGdriveFileId());
            summary.put("errorMessage", saved.getErrorMessage());
            summary.put("timestamp", Instant.now().toString());
            sseEventPublisher.publishToAdmins("backup.completed", summary);
        } catch (RuntimeException e) {
            log.debug("Failed to publish backup.completed SSE event: {}", e.getMessage());
        }
    }

    private static void ensureSufficientDiskSpace(Path dir) throws IOException {
        FileStore store = Files.getFileStore(dir);
        long usable = store.getUsableSpace();
        if (usable < MIN_BACKUP_FREE_BYTES) {
            throw new IOException("Insufficient disk space for SQLite backup: usable=" + usable + " bytes");
        }
    }

    private static void pruneOldLocalBackups(Path backupsDir) throws IOException {
        try (Stream<Path> stream = Files.list(backupsDir)) {
            List<Path> backups = stream
                    .filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().endsWith(".db.enc"))
                    .sorted(Comparator.comparing((Path p) -> p.getFileName().toString()).reversed())
                    .toList();

            for (int i = LOCAL_RETENTION_COUNT; i < backups.size(); i++) {
                Files.deleteIfExists(backups.get(i));
            }
        }
    }
}
