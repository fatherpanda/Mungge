package com.fnthero.manhwacloud.storage;

import com.fnthero.manhwacloud.config.AppProperties;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Locale;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Local filesystem StorageProvider implementation storing archives under
 * `${manhwa.data-dir}/local-storage/lib-{libraryId}/` with path-traversal protection
 * and atomic writes.
 */
@Component
public class LocalStorageProvider implements StorageProvider {

    private final Path rootDir;

    @Autowired
    public LocalStorageProvider(AppProperties appProperties) {
        this(appProperties.localStorageDir());
    }

    public LocalStorageProvider(Path rootDir) {
        this.rootDir = rootDir.toAbsolutePath().normalize();
    }

    @Override
    public UploadResult upload(Path sourceFile, UploadMetadata metadata) throws IOException {
        if (sourceFile == null || !Files.isRegularFile(sourceFile)) {
            throw new NoSuchFileException("Source file does not exist: " + sourceFile);
        }
        if (metadata == null) {
            throw new IllegalArgumentException("UploadMetadata must not be null");
        }

        String extension = extractSafeExtension(metadata.originalFilename());
        String relativePath = "lib-" + metadata.libraryId() + "/" + UUID.randomUUID() + extension;
        return save(sourceFile, relativePath);
    }

    public UploadResult uploadToSeries(Path sourceFile, UploadMetadata metadata, long seriesId) throws IOException {
        String relativePath = "lib-" + metadata.libraryId() + "/series-" + seriesId
                + "/" + UUID.randomUUID() + "/" + metadata.originalFilename();
        return save(sourceFile, relativePath);
    }

    private UploadResult save(Path sourceFile, String relativePath) throws IOException {
        Path targetPath = resolveSafe(relativePath);

        Files.createDirectories(targetPath.getParent());
        copyAtomically(sourceFile, targetPath);

        long storedSize = Files.size(targetPath);
        return new UploadResult(
                StorageType.LOCAL,
                relativePath,
                null,
                null,
                null,
                storedSize
        );
    }

    @Override
    public void downloadTo(StorageLocation location, Path targetFile) throws IOException {
        validateLocation(location);
        Path storedPath = resolveSafe(location.localPath());
        if (!Files.isRegularFile(storedPath)) {
            throw new NoSuchFileException("Stored local archive not found: " + location.localPath());
        }
        Path normalizedTarget = targetFile.toAbsolutePath().normalize();
        if (normalizedTarget.getParent() != null) {
            Files.createDirectories(normalizedTarget.getParent());
        }
        copyAtomically(storedPath, normalizedTarget);
    }

    @Override
    public void delete(StorageLocation location) throws IOException {
        validateLocation(location);
        Path storedPath = resolveSafe(location.localPath());
        Files.deleteIfExists(storedPath);
    }

    @Override
    public StorageType supportedType() {
        return StorageType.LOCAL;
    }

    private void validateLocation(StorageLocation location) {
        if (location == null || location.storageType() != StorageType.LOCAL) {
            throw new IllegalArgumentException("LocalStorageProvider only handles LOCAL storage locations");
        }
        if (location.localPath() == null || location.localPath().isBlank()) {
            throw new IllegalArgumentException("StorageLocation.localPath must not be blank");
        }
    }

    private Path resolveSafe(String relativePath) {
        Path candidate = rootDir.resolve(relativePath).normalize();
        if (!candidate.startsWith(rootDir) || candidate.equals(rootDir)) {
            throw new SecurityException("Path traversal detected in local storage path: " + relativePath);
        }
        return candidate;
    }

    private static String extractSafeExtension(String filename) {
        if (filename == null || filename.isBlank()) {
            return ".bin";
        }
        int dotIdx = filename.lastIndexOf('.');
        if (dotIdx < 0 || dotIdx == filename.length() - 1) {
            return ".bin";
        }
        String rawExt = filename.substring(dotIdx).toLowerCase(Locale.ROOT);
        if (!rawExt.matches("\\.[a-z0-9]{1,8}")) {
            return ".bin";
        }
        return rawExt;
    }

    private static void copyAtomically(Path source, Path target) throws IOException {
        Path tempFile = target.resolveSibling("." + target.getFileName() + "." + UUID.randomUUID() + ".tmp");
        boolean moved = false;
        try {
            Files.copy(source, tempFile, StandardCopyOption.REPLACE_EXISTING);
            try {
                Files.move(tempFile, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tempFile, target, StandardCopyOption.REPLACE_EXISTING);
            }
            moved = true;
        } finally {
            if (!moved) {
                Files.deleteIfExists(tempFile);
            }
        }
    }
}
