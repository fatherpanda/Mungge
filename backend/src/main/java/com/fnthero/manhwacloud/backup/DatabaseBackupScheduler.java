package com.fnthero.manhwacloud.backup;

import com.fnthero.manhwacloud.config.AppProperties;
import com.fnthero.manhwacloud.crypto.StreamingCryptoService;
import com.fnthero.manhwacloud.domain.BackupHistoryEntity;
import com.fnthero.manhwacloud.domain.BackupHistoryRepository;
import com.fnthero.manhwacloud.domain.OAuthTokenEntity;
import com.fnthero.manhwacloud.gdrive.GoogleDriveClient;
import com.fnthero.manhwacloud.gdrive.GoogleDriveOAuthService;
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
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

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

    public static final byte[] BACKUP_AAD = "manhwa-cloud-sqlite-backup-v1".getBytes(StandardCharsets.UTF_8);
    private static final int LOCAL_RETENTION_COUNT = 14;
    private static final long MIN_BACKUP_FREE_BYTES = 100L * 1024 * 1024; // 100MB safety margin
    private static final DateTimeFormatter TS_FORMAT =
            DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss").withZone(ZoneOffset.UTC);

    private final JdbcTemplate jdbcTemplate;
    private final AppProperties appProperties;
    private final StreamingCryptoService cryptoService;
    private final BackupHistoryRepository backupHistoryRepository;
    private final GoogleDriveOAuthService oauthService;
    private final GoogleDriveClient driveClient;

    public DatabaseBackupScheduler(
            JdbcTemplate jdbcTemplate,
            AppProperties appProperties,
            StreamingCryptoService cryptoService,
            BackupHistoryRepository backupHistoryRepository,
            GoogleDriveOAuthService oauthService,
            GoogleDriveClient driveClient
    ) {
        this.jdbcTemplate = jdbcTemplate;
        this.appProperties = appProperties;
        this.cryptoService = cryptoService;
        this.backupHistoryRepository = backupHistoryRepository;
        this.oauthService = oauthService;
        this.driveClient = driveClient;
    }

    @Scheduled(cron = "0 0 3 * * *")
    public void scheduledBackup() {
        runBackupNow();
    }

    public BackupHistoryEntity runBackupNow() {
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

            // 3. Upload to Google Drive `_backups/` if OAuth2 is connected
            if (oauthService.isConnected()) {
                Optional<OAuthTokenEntity> tokenMeta = oauthService.getStoredTokenMetadata();
                if (tokenMeta.isPresent()) {
                    String accessToken = oauthService.getValidAccessToken();
                    String gdriveId = driveClient.uploadResumable(
                            accessToken,
                            encryptedSnapshot,
                            encryptedSnapshot.getFileName().toString(),
                            tokenMeta.get().getBackupFolderId()
                    );
                    history.setGdriveFileId(gdriveId);
                }
            }

            // 4. Prune old local encrypted backups beyond 14
            pruneOldLocalBackups(backupsDir);

            // 5. Truncate WAL log cleanly
            jdbcTemplate.query("PRAGMA wal_checkpoint(TRUNCATE)", rs -> {});

            history.setStatus("SUCCESS");
            return backupHistoryRepository.save(history);
        } catch (Exception e) {
            history.setStatus("FAILED");
            history.setErrorMessage(e.getMessage());
            return backupHistoryRepository.save(history);
        } finally {
            try {
                Files.deleteIfExists(plainSnapshot);
            } catch (IOException ignored) {
                // Best-effort cleanup of plaintext snapshot
            }
        }
    }

    public void restoreBackup(Path encryptedBackup, Path targetDbPath) throws IOException, GeneralSecurityException {
        cryptoService.decryptFile(encryptedBackup, targetDbPath, BACKUP_AAD);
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
