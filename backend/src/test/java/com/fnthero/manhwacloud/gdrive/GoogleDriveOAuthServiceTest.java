package com.fnthero.manhwacloud.gdrive;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fnthero.manhwacloud.config.AppProperties;
import com.fnthero.manhwacloud.crypto.MasterKeyProvider;
import com.fnthero.manhwacloud.crypto.StreamingCryptoService;
import com.fnthero.manhwacloud.domain.AppSettingEntity;
import com.fnthero.manhwacloud.domain.AppSettingRepository;
import com.fnthero.manhwacloud.domain.OAuthTokenEntity;
import com.fnthero.manhwacloud.domain.OAuthTokenRepository;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class GoogleDriveOAuthServiceTest {

    private static final byte[] TOKEN_AAD = "oauth:google_drive:v1".getBytes(StandardCharsets.UTF_8);

    private GoogleDriveClient driveClient;
    private OAuthTokenRepository tokenRepository;
    private AppSettingRepository appSettingRepository;
    private StreamingCryptoService cryptoService;
    private GoogleDriveOAuthService oauthService;

    private final Map<String, AppSettingEntity> settingsStore = new ConcurrentHashMap<>();
    private OAuthTokenEntity storedToken;

    @BeforeEach
    void setUp() throws Exception {
        byte[] key = new byte[32];
        new SecureRandom().nextBytes(key);
        cryptoService = new StreamingCryptoService(new MasterKeyProvider(Base64.getEncoder().encodeToString(key)));

        driveClient = mock(GoogleDriveClient.class);
        tokenRepository = mock(OAuthTokenRepository.class);
        appSettingRepository = mock(AppSettingRepository.class);

        when(appSettingRepository.findById(anyString())).thenAnswer(invocation -> {
            String k = invocation.getArgument(0);
            return Optional.ofNullable(settingsStore.get(k));
        });
        when(appSettingRepository.save(any(AppSettingEntity.class))).thenAnswer(invocation -> {
            AppSettingEntity entity = invocation.getArgument(0);
            settingsStore.put(entity.getSettingKey(), entity);
            return entity;
        });

        when(tokenRepository.findByProvider(GoogleDriveOAuthService.PROVIDER_GOOGLE_DRIVE))
                .thenAnswer(invocation -> Optional.ofNullable(storedToken));
        when(tokenRepository.save(any(OAuthTokenEntity.class))).thenAnswer(invocation -> {
            storedToken = invocation.getArgument(0);
            return storedToken;
        });

        AppProperties appProperties = new AppProperties(
                "./data",
                null,
                null,
                null,
                new AppProperties.GoogleProperties("", "", "http://localhost:8080/api/admin/gdrive/callback")
        );

        oauthService = new GoogleDriveOAuthService(
                appProperties,
                driveClient,
                tokenRepository,
                appSettingRepository,
                cryptoService
        );
    }

    @Test
    void saveClientConfig_encryptsCredentialsAndReflectsInAuthorizationUrl() {
        oauthService.saveClientConfig(
                "client-id-1234567890",
                "super-secret-value",
                "https://manhwa.example.com/api/admin/gdrive/callback"
        );

        AppSettingEntity idEntity = settingsStore.get("gdrive.client_id");
        AppSettingEntity secretEntity = settingsStore.get("gdrive.client_secret");
        assertThat(idEntity).isNotNull();
        assertThat(idEntity.isEncrypted()).isTrue();
        assertThat(idEntity.getSettingValue()).isNotEqualTo("client-id-1234567890");
        assertThat(secretEntity).isNotNull();
        assertThat(secretEntity.isEncrypted()).isTrue();
        assertThat(secretEntity.getSettingValue()).isNotEqualTo("super-secret-value");

        GoogleDriveOAuthService.AuthorizationUrlResult authUrl = oauthService.createAuthorizationUrl();
        assertThat(authUrl.authorizationUrl())
                .contains("client_id=client-id-1234567890")
                .contains("redirect_uri=https%3A%2F%2Fmanhwa.example.com%2Fapi%2Fadmin%2Fgdrive%2Fcallback");

        // Blank secret should preserve existing encrypted secret
        oauthService.saveClientConfig(null, "", "https://manhwa2.example.com/callback");
        GoogleDriveOAuthService.ClientConfigSummary summary = oauthService.getClientConfigSummary();
        assertThat(summary.hasClientId()).isTrue();
        assertThat(summary.hasClientSecret()).isTrue();
        assertThat(summary.clientIdMasked()).isEqualTo("client...7890");
        assertThat(summary.redirectUri()).isEqualTo("https://manhwa2.example.com/callback");
    }

    @Test
    void testConnection_returnsSuccessAndQuota_whenConnected() throws Exception {
        prepareConnectedToken("valid-access-token");
        when(driveClient.getStorageQuota("valid-access-token"))
                .thenReturn(new DriveQuotaInfo(10_000L, 2_500L, 2_000L));

        GoogleDriveOAuthService.TestConnectionResult result = oauthService.testConnection();

        assertThat(result.success()).isTrue();
        assertThat(result.message()).isEqualTo("연결 정상");
        assertThat(result.quota()).isNotNull();
        assertThat(result.quota().usageBytes()).isEqualTo(2_500L);
        assertThat(result.quota().limitBytes()).isEqualTo(10_000L);
    }

    @Test
    void testConnection_returnsFailure_whenDisconnectedOrApiFails() throws Exception {
        GoogleDriveOAuthService.TestConnectionResult disconnected = oauthService.testConnection();
        assertThat(disconnected.success()).isFalse();
        assertThat(disconnected.quota()).isNull();

        prepareConnectedToken("valid-access-token");
        when(driveClient.getStorageQuota("valid-access-token"))
                .thenThrow(new IOException("Drive API unreachable"));

        GoogleDriveOAuthService.TestConnectionResult apiFailed = oauthService.testConnection();
        assertThat(apiFailed.success()).isFalse();
        assertThat(apiFailed.message()).contains("Drive API unreachable");
        assertThat(apiFailed.quota()).isNull();
    }

    @Test
    void selectTargetFolder_createsNewFolderAndBackupSubfolder() throws Exception {
        prepareConnectedToken("valid-access-token");
        when(driveClient.findOrCreateFolder("valid-access-token", "MyManhwa", null))
                .thenReturn("folder-new-1");
        when(driveClient.findOrCreateFolder("valid-access-token", "_backups", "folder-new-1"))
                .thenReturn("backup-sub-1");
        when(driveClient.getStorageQuota("valid-access-token"))
                .thenReturn(new DriveQuotaInfo(10_000L, 100L, 100L));

        GoogleDriveOAuthService.ConnectionStatus status = oauthService.selectTargetFolder(null, "MyManhwa");

        assertThat(status.connected()).isTrue();
        assertThat(status.rootFolderId()).isEqualTo("folder-new-1");
        assertThat(status.backupFolderId()).isEqualTo("backup-sub-1");
        assertThat(oauthService.getClientConfigSummary().rootFolderName()).isEqualTo("MyManhwa");
        verify(driveClient).findOrCreateFolder("valid-access-token", "MyManhwa", null);
        verify(driveClient).findOrCreateFolder("valid-access-token", "_backups", "folder-new-1");
    }

    @Test
    void selectTargetFolder_usesExistingFolderIdAndResolvesName() throws Exception {
        prepareConnectedToken("valid-access-token");
        when(driveClient.listFolders("valid-access-token", "root"))
                .thenReturn(List.of(
                        new DriveFolderItem("folder-1", "Comics"),
                        new DriveFolderItem("folder-2", "Archive")
                ));
        when(driveClient.findOrCreateFolder("valid-access-token", "_backups", "folder-2"))
                .thenReturn("backup-sub-2");
        when(driveClient.getStorageQuota("valid-access-token"))
                .thenReturn(new DriveQuotaInfo(10_000L, 100L, 100L));

        GoogleDriveOAuthService.ConnectionStatus status = oauthService.selectTargetFolder("folder-2", null);

        assertThat(status.rootFolderId()).isEqualTo("folder-2");
        assertThat(status.backupFolderId()).isEqualTo("backup-sub-2");
        GoogleDriveOAuthService.ClientConfigSummary summary = oauthService.getClientConfigSummary();
        assertThat(summary.rootFolderId()).isEqualTo("folder-2");
        assertThat(summary.rootFolderName()).isEqualTo("Archive");
    }

    private void prepareConnectedToken(String accessToken) throws Exception {
        OAuthTokenEntity entity = new OAuthTokenEntity();
        entity.setProvider(GoogleDriveOAuthService.PROVIDER_GOOGLE_DRIVE);
        entity.setAccessTokenEnc(cryptoService.encryptText(accessToken, TOKEN_AAD));
        entity.setRefreshTokenEnc(cryptoService.encryptText("refresh-token", TOKEN_AAD));
        entity.setExpiresAt(Instant.now().plusSeconds(3600).toString());
        entity.setRootFolderId("initial-root");
        entity.setBackupFolderId("initial-backup");
        this.storedToken = entity;
    }
}
