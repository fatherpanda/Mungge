package com.fnthero.manhwacloud.gdrive;

import com.fnthero.manhwacloud.config.AppProperties;
import com.fnthero.manhwacloud.crypto.StreamingCryptoService;
import com.fnthero.manhwacloud.domain.GDriveFolderEntity;
import com.fnthero.manhwacloud.domain.GDriveFolderRepository;
import com.fnthero.manhwacloud.domain.OAuthTokenEntity;
import com.fnthero.manhwacloud.storage.StorageLocation;
import com.fnthero.manhwacloud.storage.StorageProvider;
import com.fnthero.manhwacloud.storage.StorageType;
import com.fnthero.manhwacloud.storage.UploadMetadata;
import com.fnthero.manhwacloud.storage.UploadResult;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicReference;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * StorageProvider implementation that encrypts archives via Google Tink StreamingAead
 * into randomized `{UUID}.enc` files and uploads them to Google Drive with concurrency
 * limiting (Semaphore), exponential backoff retries (429/5xx/403 rateLimitExceeded),
 * and a daily-quota Circuit Breaker (quotaExceeded).
 */
@Component
public class GDriveEncryptedStorageProvider implements StorageProvider {

    private static final int DEFAULT_MAX_CONCURRENT_UPLOADS = 2;
    private static final int DEFAULT_MAX_RETRIES = 4;
    private static final long DEFAULT_BASE_BACKOFF_MS = 1000L;
    private static final Duration CIRCUIT_OPEN_DURATION = Duration.ofHours(1);
    private static final String LIBRARY_FOLDER_KEY = "__LIB__";
    private static final int ENCRYPTED_FOLDER_NAME_HEX_LEN = 20;

    private final GoogleDriveClient driveClient;
    private final GoogleDriveOAuthService oauthService;
    private final StreamingCryptoService cryptoService;
    private final GDriveFolderRepository gdriveFolderRepository;
    private final AppProperties appProperties;
    private final Semaphore uploadSemaphore;
    private final int maxRetries;
    private final long baseBackoffMs;
    private final AtomicReference<Instant> circuitOpenUntil = new AtomicReference<>(Instant.EPOCH);
    private final ConcurrentHashMap<Long, Object> libraryFolderLocks = new ConcurrentHashMap<>();

    @Autowired
    public GDriveEncryptedStorageProvider(
            GoogleDriveClient driveClient,
            GoogleDriveOAuthService oauthService,
            StreamingCryptoService cryptoService,
            GDriveFolderRepository gdriveFolderRepository,
            AppProperties appProperties
    ) {
        this(
                driveClient,
                oauthService,
                cryptoService,
                gdriveFolderRepository,
                appProperties,
                DEFAULT_MAX_CONCURRENT_UPLOADS,
                DEFAULT_MAX_RETRIES,
                DEFAULT_BASE_BACKOFF_MS
        );
    }

    public GDriveEncryptedStorageProvider(
            GoogleDriveClient driveClient,
            GoogleDriveOAuthService oauthService,
            StreamingCryptoService cryptoService,
            int maxConcurrentUploads,
            int maxRetries,
            long baseBackoffMs
    ) {
        this(driveClient, oauthService, cryptoService, null, null, maxConcurrentUploads, maxRetries, baseBackoffMs);
    }

    public GDriveEncryptedStorageProvider(
            GoogleDriveClient driveClient,
            GoogleDriveOAuthService oauthService,
            StreamingCryptoService cryptoService,
            GDriveFolderRepository gdriveFolderRepository,
            int maxConcurrentUploads,
            int maxRetries,
            long baseBackoffMs
    ) {
        this(driveClient, oauthService, cryptoService, gdriveFolderRepository, null, maxConcurrentUploads, maxRetries, baseBackoffMs);
    }

    public GDriveEncryptedStorageProvider(
            GoogleDriveClient driveClient,
            GoogleDriveOAuthService oauthService,
            StreamingCryptoService cryptoService,
            GDriveFolderRepository gdriveFolderRepository,
            AppProperties appProperties,
            int maxConcurrentUploads,
            int maxRetries,
            long baseBackoffMs
    ) {
        this.driveClient = driveClient;
        this.oauthService = oauthService;
        this.cryptoService = cryptoService;
        this.gdriveFolderRepository = gdriveFolderRepository;
        this.appProperties = appProperties;
        this.uploadSemaphore = new Semaphore(maxConcurrentUploads);
        this.maxRetries = maxRetries;
        this.baseBackoffMs = baseBackoffMs;
    }

    @Override
    public UploadResult upload(Path sourceFile, UploadMetadata metadata) throws IOException {
        String encryptedName = (metadata.encryptedName() != null && !metadata.encryptedName().isBlank())
                ? metadata.encryptedName()
                : UUID.randomUUID() + ".enc";
        byte[] aad = metadata.associatedData() != null
                ? metadata.associatedData()
                : encryptedName.getBytes(StandardCharsets.UTF_8);

        return storeEncrypted(sourceFile, encryptedName, aad, tempEncrypted -> {
            OAuthTokenEntity tokenMeta = oauthService.getStoredTokenMetadata()
                    .orElseThrow(() -> new IllegalStateException("Google Drive is not connected"));

            String rootFolderId = normalizeRootFolderId(tokenMeta.getRootFolderId());
            String targetFolderId = resolveTargetFolderId(
                    rootFolderId,
                    metadata.libraryId(),
                    metadata.relativeDirPath()
            );

            return executeWithRetry(() -> {
                String accessToken = getAccessTokenUnchecked();
                return driveClient.uploadResumable(accessToken, tempEncrypted, encryptedName, targetFolderId);
            });
        });
    }

    public void replace(Path sourceFile, StorageLocation location) throws IOException {
        byte[] aad = location.encryptedName().getBytes(StandardCharsets.UTF_8);
        storeEncrypted(sourceFile, location.encryptedName(), aad, encrypted -> executeWithRetry(() -> {
            driveClient.replaceResumable(getAccessTokenUnchecked(), encrypted, location.gdriveFileId());
            return location.gdriveFileId();
        }));
    }

    private UploadResult storeEncrypted(Path sourceFile, String encryptedName, byte[] aad, UploadAction upload)
            throws IOException {
        ensureCircuitClosed();
        Path tempEncrypted = createEncryptedTempFile();
        try {
            cryptoService.encryptFile(sourceFile, tempEncrypted, aad);
            long encryptedSize = Files.size(tempEncrypted);

            uploadSemaphore.acquire();
            try {
                return new UploadResult(
                        StorageType.GDRIVE_ENC,
                        null,
                        upload.transfer(tempEncrypted),
                        encryptedName,
                        cryptoService.currentKeyId(),
                        encryptedSize
                );
            } finally {
                uploadSemaphore.release();
            }
        } catch (GeneralSecurityException e) {
            throw new IOException("Failed to encrypt archive before Google Drive upload", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted while waiting for Google Drive upload slot", e);
        } finally {
            Files.deleteIfExists(tempEncrypted);
        }
    }

    @FunctionalInterface
    private interface UploadAction {
        String transfer(Path encryptedFile) throws IOException;
    }

    private Path createEncryptedTempFile() throws IOException {
        if (appProperties != null) {
            Path tempDir = appProperties.cacheDir().resolve(".tmp");
            Files.createDirectories(tempDir);
            return Files.createTempFile(tempDir, "manhwa-enc-up-", ".enc");
        }
        return Files.createTempFile("manhwa-enc-up-", ".enc");
    }

    @Override
    public void downloadTo(StorageLocation location, Path targetFile) throws IOException {
        downloadTo(location, targetFile, null);
    }

    @Override
    public void downloadTo(
            StorageLocation location,
            Path targetFile,
            ProgressListener progressListener
    ) throws IOException {
        if (location == null || location.storageType() != StorageType.GDRIVE_ENC) {
            throw new IllegalArgumentException("GDriveEncryptedStorageProvider only handles GDRIVE_ENC locations");
        }
        if (location.gdriveFileId() == null || location.gdriveFileId().isBlank()) {
            throw new IllegalArgumentException("gdriveFileId must not be blank");
        }
        ensureCircuitClosed();

        byte[] aad = location.associatedData() != null
                ? location.associatedData()
                : (location.encryptedName() != null
                        ? location.encryptedName().getBytes(StandardCharsets.UTF_8)
                        : new byte[0]);

        try {
            executeWithRetry(() -> {
                String accessToken = getAccessTokenUnchecked();
                driveClient.downloadStream(accessToken, location.gdriveFileId(), (rawIn, totalBytes) -> {
                    InputStream streamToDecrypt = progressListener != null
                            ? new CountingProgressInputStream(rawIn, totalBytes, progressListener)
                            : rawIn;
                    try {
                        cryptoService.decryptStream(streamToDecrypt, targetFile, aad);
                    } catch (GeneralSecurityException e) {
                        throw new IOException("Failed to decrypt downloaded Google Drive archive", e);
                    }
                });
                return null;
            });
        } catch (IOException e) {
            if (e.getCause() instanceof GeneralSecurityException) {
                throw e;
            }
            throw e;
        }
    }

    private static final class CountingProgressInputStream extends FilterInputStream {
        private static final long PROGRESS_EMIT_STEP_BYTES = 262_144L;
        private final long totalBytes;
        private final ProgressListener listener;
        private long bytesRead = 0L;
        private long lastEmittedBytes = 0L;

        CountingProgressInputStream(InputStream in, long totalBytes, ProgressListener listener) {
            super(in);
            this.totalBytes = totalBytes;
            this.listener = listener;
        }

        @Override
        public int read() throws IOException {
            int b = super.read();
            if (b != -1) {
                advance(1);
            }
            return b;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            int n = super.read(b, off, len);
            if (n > 0) {
                advance(n);
            }
            return n;
        }

        private void advance(long delta) {
            bytesRead += delta;
            if (bytesRead - lastEmittedBytes >= PROGRESS_EMIT_STEP_BYTES
                    || (totalBytes > 0 && bytesRead >= totalBytes)) {
                lastEmittedBytes = bytesRead;
                listener.onProgress(bytesRead, totalBytes);
            }
        }
    }

    @Override
    public void delete(StorageLocation location) throws IOException {
        if (location == null || location.storageType() != StorageType.GDRIVE_ENC) {
            throw new IllegalArgumentException("GDriveEncryptedStorageProvider only handles GDRIVE_ENC locations");
        }
        if (location.gdriveFileId() == null || location.gdriveFileId().isBlank()) {
            return;
        }
        executeWithRetry(() -> {
            String accessToken = getAccessTokenUnchecked();
            driveClient.deleteFile(accessToken, location.gdriveFileId());
            return null;
        });
    }

    @Override
    public StorageType supportedType() {
        return StorageType.GDRIVE_ENC;
    }

    public boolean isCircuitOpen() {
        return Instant.now().isBefore(circuitOpenUntil.get());
    }

    public void resetCircuitBreaker() {
        circuitOpenUntil.set(Instant.EPOCH);
    }

    private String resolveTargetFolderId(String rootFolderId, long libraryId, String relativeDirPath)
            throws IOException {
        Object lock = libraryFolderLocks.computeIfAbsent(libraryId, id -> new Object());
        synchronized (lock) {
            String encryptedLibFolderName = cryptoService.hmacSha256Hex(
                    "lib:" + libraryId,
                    ENCRYPTED_FOLDER_NAME_HEX_LEN
            );
            String currentParentId = findOrCreateCachedFolder(
                    rootFolderId,
                    libraryId,
                    LIBRARY_FOLDER_KEY,
                    encryptedLibFolderName,
                    rootFolderId
            );

            List<String> segments = parseRelativeDirSegments(relativeDirPath);
            if (segments.isEmpty()) {
                return currentParentId;
            }

            StringBuilder cumulative = new StringBuilder();
            for (String segment : segments) {
                if (cumulative.length() > 0) {
                    cumulative.append('/');
                }
                cumulative.append(segment);
                String cumulativePath = cumulative.toString();
                String encryptedSegmentName = cryptoService.hmacSha256Hex(
                        "dir:" + libraryId + ":" + cumulativePath,
                        ENCRYPTED_FOLDER_NAME_HEX_LEN
                );
                currentParentId = findOrCreateCachedFolder(
                        rootFolderId,
                        libraryId,
                        cumulativePath,
                        encryptedSegmentName,
                        currentParentId
                );
            }
            return currentParentId;
        }
    }

    private String findOrCreateCachedFolder(
            String rootFolderId,
            long libraryId,
            String relativeDirPath,
            String encryptedFolderName,
            String parentGdriveFolderId
    ) throws IOException {
        if (gdriveFolderRepository != null) {
            Optional<GDriveFolderEntity> cached = gdriveFolderRepository
                    .findByRootFolderIdAndLibraryIdAndRelativeDirPath(rootFolderId, libraryId, relativeDirPath);
            if (cached.isPresent()) {
                return cached.get().getGdriveFolderId();
            }
        }

        String folderId = executeWithRetry(() -> {
            String accessToken = getAccessTokenUnchecked();
            return driveClient.findOrCreateFolder(accessToken, encryptedFolderName, parentGdriveFolderId);
        });

        if (gdriveFolderRepository != null) {
            GDriveFolderEntity entity = new GDriveFolderEntity();
            entity.setRootFolderId(rootFolderId);
            entity.setLibraryId(libraryId);
            entity.setRelativeDirPath(relativeDirPath);
            entity.setEncryptedFolderName(encryptedFolderName);
            entity.setGdriveFolderId(folderId);
            gdriveFolderRepository.save(entity);
        }
        return folderId;
    }

    private static String normalizeRootFolderId(String rootFolderId) {
        if (rootFolderId == null || rootFolderId.isBlank()) {
            return "root";
        }
        return rootFolderId.trim();
    }

    private static List<String> parseRelativeDirSegments(String relativeDirPath) {
        if (relativeDirPath == null || relativeDirPath.isBlank()) {
            return List.of();
        }
        String normalized = relativeDirPath.replace('\\', '/');
        String[] rawParts = normalized.split("/");
        List<String> segments = new ArrayList<>();
        for (String rawPart : rawParts) {
            String part = rawPart.trim();
            if (part.isEmpty() || ".".equals(part)) {
                continue;
            }
            if ("..".equals(part)) {
                throw new IllegalArgumentException("Invalid relativeDirPath segment: '..'");
            }
            segments.add(part);
        }
        return segments;
    }

    private void ensureCircuitClosed() throws IOException {
        Instant openUntil = circuitOpenUntil.get();
        if (Instant.now().isBefore(openUntil)) {
            throw new IOException("Google Drive Circuit Breaker is OPEN until " + openUntil + " (quotaExceeded)");
        }
    }

    private String getAccessTokenUnchecked() throws IOException {
        try {
            return oauthService.getValidAccessToken();
        } catch (GeneralSecurityException e) {
            throw new IOException("Failed to decrypt Google Drive OAuth token", e);
        }
    }

    private <T> T executeWithRetry(DriveCallable<T> action) throws IOException {
        int attempt = 0;
        while (true) {
            try {
                return action.call();
            } catch (GoogleDriveApiException e) {
                if (e.isQuotaExceeded()) {
                    circuitOpenUntil.set(Instant.now().plus(CIRCUIT_OPEN_DURATION));
                    throw e;
                }
                if (!e.isRetryableRateLimitOrServerError() || attempt >= maxRetries) {
                    throw e;
                }
                long delayMs = baseBackoffMs * (1L << attempt);
                attempt++;
                if (delayMs > 0) {
                    try {
                        Thread.sleep(delayMs);
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        throw new IOException("Retry backoff interrupted", ie);
                    }
                }
            }
        }
    }

    @FunctionalInterface
    private interface DriveCallable<T> {
        T call() throws IOException;
    }
}
