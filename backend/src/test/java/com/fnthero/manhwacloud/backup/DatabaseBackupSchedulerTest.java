package com.fnthero.manhwacloud.backup;

import static org.assertj.core.api.Assertions.assertThat;

import com.fnthero.manhwacloud.config.AppProperties;
import com.fnthero.manhwacloud.config.DataDirectoryInitializer;
import com.fnthero.manhwacloud.domain.BackupHistoryEntity;
import com.fnthero.manhwacloud.domain.LibraryEntity;
import com.fnthero.manhwacloud.domain.LibraryRepository;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@SpringBootTest
@ActiveProfiles("test")
class DatabaseBackupSchedulerTest {

    @TempDir
    static Path tempDataDir;

    @DynamicPropertySource
    static void registerProperties(DynamicPropertyRegistry registry) {
        DataDirectoryInitializer.ensureDirectories(tempDataDir);
        registry.add("manhwa.data-dir", () -> tempDataDir.toAbsolutePath().toString());
    }

    @Autowired
    private DatabaseBackupScheduler backupScheduler;

    @Autowired
    private LibraryRepository libraryRepository;

    @Autowired
    private AppProperties appProperties;

    @Test
    void vacuumIntoEncryptDecryptAndVerifyRestoredSqliteIntegrity() throws Exception {
        LibraryEntity lib = new LibraryEntity();
        lib.setName("BackupVerificationLibrary");
        lib.setType("MANGA");
        lib.setGroupingMode("AUTO_SERIES");
        lib.setDefaultStorageType("LOCAL");
        libraryRepository.save(lib);

        BackupHistoryEntity history = backupScheduler.runBackupNow();
        assertThat(history.getStatus()).isEqualTo("SUCCESS");
        assertThat(history.getFilename()).endsWith(".db.enc");
        assertThat(history.getFileSize()).isGreaterThan(0L);

        Path encryptedBackup = appProperties.backupsDir().resolve(history.getFilename());
        Path plainSnapshot = appProperties.backupsDir().resolve(history.getFilename().replace(".enc", ""));
        assertThat(Files.exists(encryptedBackup)).isTrue();
        assertThat(Files.exists(plainSnapshot)).isFalse();

        // Restore encrypted backup into an isolated SQLite file and query it directly
        Path restoredDb = tempDataDir.resolve("restored/manhwa-restored.db");
        backupScheduler.restoreBackup(encryptedBackup, restoredDb);
        assertThat(Files.exists(restoredDb)).isTrue();

        try (Connection conn = DriverManager.getConnection("jdbc:sqlite:" + restoredDb.toAbsolutePath());
             Statement stmt = conn.createStatement()) {
            try (ResultSet rs = stmt.executeQuery("PRAGMA integrity_check")) {
                assertThat(rs.next()).isTrue();
                assertThat(rs.getString(1)).isEqualTo("ok");
            }
            try (ResultSet rs = stmt.executeQuery("SELECT name FROM libraries WHERE name = 'BackupVerificationLibrary'")) {
                assertThat(rs.next()).isTrue();
                assertThat(rs.getString(1)).isEqualTo("BackupVerificationLibrary");
            }
        }
    }
}
