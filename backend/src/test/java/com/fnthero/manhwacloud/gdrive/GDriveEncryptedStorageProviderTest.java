package com.fnthero.manhwacloud.gdrive;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fnthero.manhwacloud.crypto.MasterKeyProvider;
import com.fnthero.manhwacloud.crypto.StreamingCryptoService;
import com.fnthero.manhwacloud.domain.OAuthTokenEntity;
import com.fnthero.manhwacloud.storage.StorageLocation;
import com.fnthero.manhwacloud.storage.StorageType;
import com.fnthero.manhwacloud.storage.UploadMetadata;
import com.fnthero.manhwacloud.storage.UploadResult;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class GDriveEncryptedStorageProviderTest {

    @TempDir
    Path tempDir;

    private GoogleDriveClient driveClient;
    private GoogleDriveOAuthService oauthService;
    private StreamingCryptoService cryptoService;
    private GDriveEncryptedStorageProvider provider;
    private final Map<String, byte[]> fakeRemoteStore = new ConcurrentHashMap<>();

    @BeforeEach
    void setUp() throws Exception {
        byte[] key = new byte[32];
        new SecureRandom().nextBytes(key);
        cryptoService = new StreamingCryptoService(new MasterKeyProvider(Base64.getEncoder().encodeToString(key)));

        driveClient = mock(GoogleDriveClient.class);
        oauthService = mock(GoogleDriveOAuthService.class);

        OAuthTokenEntity tokenMeta = new OAuthTokenEntity();
        tokenMeta.setRootFolderId("root-folder-123");
        tokenMeta.setBackupFolderId("backup-folder-456");

        when(oauthService.getStoredTokenMetadata()).thenReturn(Optional.of(tokenMeta));
        when(oauthService.getValidAccessToken()).thenReturn("valid-access-token");
        when(driveClient.findOrCreateFolder(anyString(), anyString(), anyString())).thenReturn("lib-folder-id");

        // baseBackoffMs=1 for fast unit tests
        provider = new GDriveEncryptedStorageProvider(driveClient, oauthService, cryptoService, 2, 3, 1L);
    }

    @Test
    void encryptsOnUploadAndDecryptsBackToExactOriginalBytes() throws Exception {
        byte[] original = new byte[512 * 1024];
        new SecureRandom().nextBytes(original);
        Path source = tempDir.resolve("chapter01.cbz");
        Files.write(source, original);

        when(driveClient.uploadResumable(anyString(), any(Path.class), anyString(), anyString()))
                .thenAnswer(inv -> {
                    Path encryptedFile = inv.getArgument(1);
                    String remoteName = inv.getArgument(2);
                    assertThat(remoteName).endsWith(".enc");
                    byte[] encBytes = Files.readAllBytes(encryptedFile);
                    assertThat(encBytes).isNotEqualTo(original);
                    fakeRemoteStore.put("gdrive-id-1", encBytes);
                    return "gdrive-id-1";
                });

        UploadResult result = provider.upload(source, new UploadMetadata(1L, "chapter01.cbz", "sha256-abc"));
        assertThat(result.storageType()).isEqualTo(StorageType.GDRIVE_ENC);
        assertThat(result.gdriveFileId()).isEqualTo("gdrive-id-1");
        assertThat(result.encryptedName()).endsWith(".enc");
        assertThat(result.keyId()).isEqualTo("tink-v1-1");

        when(driveClient.getStorageQuota(anyString())).thenReturn(new DriveQuotaInfo(100, 10, 10));
        org.mockito.Mockito.doAnswer(inv -> {
            String fileId = inv.getArgument(1);
            Path target = inv.getArgument(2);
            Files.write(target, fakeRemoteStore.get(fileId));
            return null;
        }).when(driveClient).downloadFile(anyString(), anyString(), any(Path.class));
        org.mockito.Mockito.doCallRealMethod()
                .when(driveClient).downloadStream(anyString(), anyString(), any());

        Path downloaded = tempDir.resolve("restored.cbz");
        StorageLocation location = new StorageLocation(
                StorageType.GDRIVE_ENC,
                null,
                result.gdriveFileId(),
                result.encryptedName(),
                result.keyId(),
                null
        );
        provider.downloadTo(location, downloaded);

        assertThat(Files.readAllBytes(downloaded)).isEqualTo(original);
    }

    @Test
    void retriesOn403RateLimitExceededWithExponentialBackoff() throws Exception {
        Path source = tempDir.resolve("retry.cbz");
        Files.writeString(source, "retry-payload");

        AtomicInteger attempts = new AtomicInteger(0);
        when(driveClient.uploadResumable(anyString(), any(Path.class), anyString(), anyString()))
                .thenAnswer(inv -> {
                    int n = attempts.incrementAndGet();
                    if (n <= 2) {
                        throw new GoogleDriveApiException(403, "rateLimitExceeded", "Rate limit exceeded");
                    }
                    return "gdrive-id-after-retry";
                });

        UploadResult result = provider.upload(source, new UploadMetadata(1L, "retry.cbz", "sha256-retry"));
        assertThat(result.gdriveFileId()).isEqualTo("gdrive-id-after-retry");
        verify(driveClient, times(3)).uploadResumable(anyString(), any(Path.class), anyString(), anyString());
    }

    @Test
    void opensCircuitBreakerOnQuotaExceeded() throws Exception {
        Path source = tempDir.resolve("quota.cbz");
        Files.writeString(source, "quota-payload");

        when(driveClient.uploadResumable(anyString(), any(Path.class), anyString(), anyString()))
                .thenThrow(new GoogleDriveApiException(403, "quotaExceeded", "Daily 750GB quota exceeded"));

        assertThatThrownBy(() -> provider.upload(source, new UploadMetadata(1L, "quota.cbz", "sha256-q")))
                .isInstanceOf(GoogleDriveApiException.class);
        assertThat(provider.isCircuitOpen()).isTrue();

        // Subsequent call fails immediately without hitting Drive API
        assertThatThrownBy(() -> provider.upload(source, new UploadMetadata(1L, "quota2.cbz", "sha256-q2")))
                .isInstanceOf(IOException.class)
                .hasMessageContaining("Circuit Breaker is OPEN");
        verify(driveClient, times(1)).uploadResumable(anyString(), any(Path.class), anyString(), anyString());
    }
}
