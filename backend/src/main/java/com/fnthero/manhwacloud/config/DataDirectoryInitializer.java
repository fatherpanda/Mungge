package com.fnthero.manhwacloud.config;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.springframework.boot.context.event.ApplicationEnvironmentPreparedEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.core.env.ConfigurableEnvironment;

/**
 * Ensures the SQLite database directory and runtime data subdirectories exist
 * before HikariCP/Flyway initialize the database file.
 */
public class DataDirectoryInitializer implements ApplicationListener<ApplicationEnvironmentPreparedEvent> {

    private static final List<String> SUB_DIRECTORIES = List.of(
            "db",
            "thumbnails",
            "cache",
            "watch",
            "backups",
            "local-storage"
    );

    @Override
    public void onApplicationEvent(ApplicationEnvironmentPreparedEvent event) {
        ConfigurableEnvironment environment = event.getEnvironment();
        String dataDir = environment.getProperty("manhwa.data-dir", "./data");
        ensureDirectories(Path.of(dataDir));
    }

    public static void ensureDirectories(Path baseDir) {
        try {
            Files.createDirectories(baseDir);
            for (String subDir : SUB_DIRECTORIES) {
                Files.createDirectories(baseDir.resolve(subDir));
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to initialize manhwa data directories under " + baseDir, e);
        }
    }
}
