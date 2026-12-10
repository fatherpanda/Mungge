package com.fnthero.manhwacloud.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import java.nio.file.Path;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties(prefix = "manhwa")
public record AppProperties(
        @NotBlank String dataDir,
        @Valid CacheProperties cache,
        @Valid SecurityProperties security,
        @Valid CryptoProperties crypto,
        @Valid GoogleProperties google
) {
    public AppProperties {
        cache = cache != null ? cache : new CacheProperties(20, 7, 5);
        security = security != null ? security : new SecurityProperties("");
        crypto = crypto != null ? crypto : new CryptoProperties("");
        google = google != null ? google : new GoogleProperties("", "", "http://localhost:8080/api/admin/gdrive/callback");
    }

    public Path basePath() {
        return Path.of(dataDir).toAbsolutePath().normalize();
    }

    public Path dbDir() {
        return basePath().resolve("db");
    }

    public Path thumbnailsDir() {
        return basePath().resolve("thumbnails");
    }

    public Path cacheDir() {
        return basePath().resolve("cache");
    }

    public Path watchDir() {
        return basePath().resolve("watch");
    }

    public Path backupsDir() {
        return basePath().resolve("backups");
    }

    public Path localStorageDir() {
        return basePath().resolve("local-storage");
    }

    public record CacheProperties(
            @Min(1) int maxGb,
            @Min(1) int ttlDays,
            @Min(1) int minFreeGb
    ) {
    }

    public record SecurityProperties(
            String jwtSecret
    ) {
    }

    public record CryptoProperties(
            String masterKey
    ) {
    }

    public record GoogleProperties(
            String clientId,
            String clientSecret,
            String redirectUri
    ) {
    }
}
