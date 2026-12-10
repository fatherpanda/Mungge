package com.fnthero.manhwacloud.gdrive;

import com.fnthero.manhwacloud.config.AppProperties;
import com.fnthero.manhwacloud.crypto.StreamingCryptoService;
import com.fnthero.manhwacloud.domain.AppSettingEntity;
import com.fnthero.manhwacloud.domain.AppSettingRepository;
import com.fnthero.manhwacloud.domain.OAuthTokenEntity;
import com.fnthero.manhwacloud.domain.OAuthTokenRepository;
import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import org.springframework.stereotype.Service;

/**
 * Manages Google Drive OAuth2 authorization (state CSRF + PKCE + least-privilege `drive.file` scope),
 * encrypted token storage via StreamingCryptoService, and ReentrantLock + Double-Check token refresh.
 */
@Service
public class GoogleDriveOAuthService {

    public static final String PROVIDER_GOOGLE_DRIVE = "GOOGLE_DRIVE";
    public static final String DRIVE_FILE_SCOPE = "https://www.googleapis.com/auth/drive.file";
    private static final String AUTH_ENDPOINT = "https://accounts.google.com/o/oauth2/v2/auth";
    private static final byte[] TOKEN_AAD = "oauth:google_drive:v1".getBytes(StandardCharsets.UTF_8);
    private static final byte[] SETTINGS_AAD = "settings:google_drive:v1".getBytes(StandardCharsets.UTF_8);
    private static final String KEY_CLIENT_ID = "gdrive.client_id";
    private static final String KEY_CLIENT_SECRET = "gdrive.client_secret";
    private static final String KEY_REDIRECT_URI = "gdrive.redirect_uri";
    private static final String KEY_ROOT_FOLDER_ID = "gdrive.root_folder_id";
    private static final String KEY_ROOT_FOLDER_NAME = "gdrive.root_folder_name";
    private static final String KEY_BACKUP_FOLDER_ID = "gdrive.backup_folder_id";
    private static final long STATE_TTL_SECONDS = 600L;
    private static final long REFRESH_SKEW_SECONDS = 300L;

    private final AppProperties appProperties;
    private final GoogleDriveClient driveClient;
    private final OAuthTokenRepository tokenRepository;
    private final AppSettingRepository appSettingRepository;
    private final StreamingCryptoService cryptoService;
    private final SecureRandom secureRandom = new SecureRandom();
    private final ReentrantLock refreshLock = new ReentrantLock();
    private final Map<String, PendingAuthState> pendingStates = new ConcurrentHashMap<>();

    public GoogleDriveOAuthService(
            AppProperties appProperties,
            GoogleDriveClient driveClient,
            OAuthTokenRepository tokenRepository,
            AppSettingRepository appSettingRepository,
            StreamingCryptoService cryptoService
    ) {
        this.appProperties = appProperties;
        this.driveClient = driveClient;
        this.tokenRepository = tokenRepository;
        this.appSettingRepository = appSettingRepository;
        this.cryptoService = cryptoService;
    }

    public AuthorizationUrlResult createAuthorizationUrl() {
        validateClientConfig();
        cleanupExpiredStates();

        String state = randomUrlSafeToken(24);
        String codeVerifier = randomUrlSafeToken(48);
        String codeChallenge = sha256Base64Url(codeVerifier);

        pendingStates.put(state, new PendingAuthState(codeVerifier, Instant.now().plusSeconds(STATE_TTL_SECONDS)));

        String clientId = resolveClientId();
        String redirectUri = resolveRedirectUri();
        String url = AUTH_ENDPOINT
                + "?response_type=code"
                + "&client_id=" + urlEncode(clientId)
                + "&redirect_uri=" + urlEncode(redirectUri)
                + "&scope=" + urlEncode(DRIVE_FILE_SCOPE)
                + "&access_type=offline"
                + "&prompt=consent"
                + "&state=" + urlEncode(state)
                + "&code_challenge=" + urlEncode(codeChallenge)
                + "&code_challenge_method=S256";

        return new AuthorizationUrlResult(url, state);
    }

    public OAuthTokenEntity handleCallback(String code, String state) throws IOException, GeneralSecurityException {
        validateClientConfig();
        PendingAuthState pending = state != null ? pendingStates.remove(state) : null;
        if (pending == null || pending.expiresAt().isBefore(Instant.now())) {
            throw new SecurityException("Invalid or expired OAuth2 state parameter");
        }

        DriveTokenResponse tokenResp = driveClient.exchangeAuthorizationCode(
                resolveClientId(),
                resolveClientSecret(),
                resolveRedirectUri(),
                code,
                pending.codeVerifier()
        );

        String rootFolderId = driveClient.findOrCreateFolder(tokenResp.accessToken(), "_manhwa_cloud", null);
        String backupFolderId = driveClient.findOrCreateFolder(tokenResp.accessToken(), "_backups", rootFolderId);

        OAuthTokenEntity entity = tokenRepository.findByProvider(PROVIDER_GOOGLE_DRIVE)
                .orElseGet(OAuthTokenEntity::new);
        entity.setProvider(PROVIDER_GOOGLE_DRIVE);
        entity.setAccessTokenEnc(cryptoService.encryptText(tokenResp.accessToken(), TOKEN_AAD));

        if (tokenResp.refreshToken() != null && !tokenResp.refreshToken().isBlank()) {
            entity.setRefreshTokenEnc(cryptoService.encryptText(tokenResp.refreshToken(), TOKEN_AAD));
        } else if (entity.getRefreshTokenEnc() == null) {
            throw new IOException("Google OAuth2 did not return a refresh_token");
        }

        entity.setExpiresAt(Instant.now().plusSeconds(tokenResp.expiresInSeconds()).toString());
        entity.setRootFolderId(rootFolderId);
        entity.setBackupFolderId(backupFolderId);
        OAuthTokenEntity saved = tokenRepository.save(entity);
        saveSetting(KEY_ROOT_FOLDER_ID, rootFolderId, false);
        saveSetting(KEY_ROOT_FOLDER_NAME, "_manhwa_cloud", false);
        saveSetting(KEY_BACKUP_FOLDER_ID, backupFolderId, false);
        return saved;
    }

    public String getValidAccessToken() throws IOException, GeneralSecurityException {
        OAuthTokenEntity token = tokenRepository.findByProvider(PROVIDER_GOOGLE_DRIVE)
                .orElseThrow(() -> new IllegalStateException("Google Drive is not connected"));

        if (!needsRefresh(token)) {
            return cryptoService.decryptText(token.getAccessTokenEnc(), TOKEN_AAD);
        }

        refreshLock.lock();
        try {
            // Double-check after acquiring lock
            OAuthTokenEntity latest = tokenRepository.findByProvider(PROVIDER_GOOGLE_DRIVE)
                    .orElseThrow(() -> new IllegalStateException("Google Drive is not connected"));
            if (!needsRefresh(latest)) {
                return cryptoService.decryptText(latest.getAccessTokenEnc(), TOKEN_AAD);
            }

            validateClientConfig();
            String refreshToken = cryptoService.decryptText(latest.getRefreshTokenEnc(), TOKEN_AAD);
            DriveTokenResponse refreshed = driveClient.refreshAccessToken(
                    resolveClientId(),
                    resolveClientSecret(),
                    refreshToken
            );

            latest.setAccessTokenEnc(cryptoService.encryptText(refreshed.accessToken(), TOKEN_AAD));
            latest.setExpiresAt(Instant.now().plusSeconds(refreshed.expiresInSeconds()).toString());
            tokenRepository.save(latest);
            return refreshed.accessToken();
        } finally {
            refreshLock.unlock();
        }
    }

    public Optional<OAuthTokenEntity> getStoredTokenMetadata() {
        return tokenRepository.findByProvider(PROVIDER_GOOGLE_DRIVE);
    }

    public boolean isConnected() {
        return tokenRepository.findByProvider(PROVIDER_GOOGLE_DRIVE).isPresent();
    }

    public ConnectionStatus getConnectionStatus() {
        Optional<OAuthTokenEntity> opt = tokenRepository.findByProvider(PROVIDER_GOOGLE_DRIVE);
        if (opt.isEmpty()) {
            return new ConnectionStatus(false, null, null, null, null);
        }
        OAuthTokenEntity entity = opt.get();
        DriveQuotaInfo quota = null;
        String error = null;
        try {
            String accessToken = getValidAccessToken();
            quota = driveClient.getStorageQuota(accessToken);
        } catch (Exception e) {
            error = e.getMessage();
        }
        return new ConnectionStatus(true, entity.getRootFolderId(), entity.getBackupFolderId(), quota, error);
    }

    public void saveClientConfig(String clientId, String clientSecret, String redirectUri) {
        if (clientId != null && !clientId.isBlank()) {
            saveSetting(KEY_CLIENT_ID, clientId.trim(), true);
        }
        if (clientSecret != null && !clientSecret.isBlank()) {
            saveSetting(KEY_CLIENT_SECRET, clientSecret.trim(), true);
        }
        if (redirectUri != null && !redirectUri.isBlank()) {
            saveSetting(KEY_REDIRECT_URI, redirectUri.trim(), false);
        }
    }

    public ClientConfigSummary getClientConfigSummary() {
        String clientId = resolveClientId();
        String clientSecret = resolveClientSecret();
        String redirectUri = resolveRedirectUri();
        boolean hasClientId = clientId != null && !clientId.isBlank();
        boolean hasClientSecret = clientSecret != null && !clientSecret.isBlank();
        String masked = hasClientId ? maskClientId(clientId) : null;

        String rootFolderId = getSetting(KEY_ROOT_FOLDER_ID)
                .orElseGet(() -> tokenRepository.findByProvider(PROVIDER_GOOGLE_DRIVE)
                        .map(OAuthTokenEntity::getRootFolderId)
                        .orElse(null));
        String rootFolderName = getSetting(KEY_ROOT_FOLDER_NAME).orElse(null);

        return new ClientConfigSummary(hasClientId, hasClientSecret, masked, redirectUri, rootFolderId, rootFolderName);
    }

    public TestConnectionResult testConnection() {
        try {
            String token = getValidAccessToken();
            DriveQuotaInfo quota = driveClient.getStorageQuota(token);
            return new TestConnectionResult(true, "연결 정상", quota);
        } catch (Exception e) {
            String message = (e.getMessage() != null && !e.getMessage().isBlank())
                    ? e.getMessage()
                    : e.getClass().getSimpleName();
            return new TestConnectionResult(false, message, null);
        }
    }

    public List<DriveFolderItem> listFolders() throws IOException, GeneralSecurityException {
        String token = getValidAccessToken();
        return driveClient.listFolders(token, "root");
    }

    public ConnectionStatus selectTargetFolder(String folderId, String newFolderName)
            throws IOException, GeneralSecurityException {
        String token = getValidAccessToken();
        String targetFolderId;
        String targetFolderName;

        if (newFolderName != null && !newFolderName.isBlank()) {
            targetFolderName = newFolderName.trim();
            targetFolderId = driveClient.findOrCreateFolder(token, targetFolderName, null);
        } else if (folderId != null && !folderId.isBlank()) {
            targetFolderId = folderId.trim();
            targetFolderName = driveClient.listFolders(token, "root").stream()
                    .filter(item -> targetFolderId.equals(item.id()))
                    .map(DriveFolderItem::name)
                    .findFirst()
                    .orElse(targetFolderId);
        } else {
            throw new IllegalArgumentException("folderId 또는 newFolderName 중 하나는 필수입니다.");
        }

        String backupFolderId = driveClient.findOrCreateFolder(token, "_backups", targetFolderId);

        OAuthTokenEntity entity = tokenRepository.findByProvider(PROVIDER_GOOGLE_DRIVE)
                .orElseThrow(() -> new IllegalStateException("Google Drive is not connected"));
        entity.setRootFolderId(targetFolderId);
        entity.setBackupFolderId(backupFolderId);
        tokenRepository.save(entity);

        saveSetting(KEY_ROOT_FOLDER_ID, targetFolderId, false);
        saveSetting(KEY_ROOT_FOLDER_NAME, targetFolderName, false);
        saveSetting(KEY_BACKUP_FOLDER_ID, backupFolderId, false);

        return getConnectionStatus();
    }

    private boolean needsRefresh(OAuthTokenEntity token) {
        if (token.getExpiresAt() == null || token.getExpiresAt().isBlank()) {
            return true;
        }
        Instant expiresAt = Instant.parse(token.getExpiresAt());
        return Instant.now().plusSeconds(REFRESH_SKEW_SECONDS).isAfter(expiresAt);
    }

    private void validateClientConfig() {
        String clientId = resolveClientId();
        String clientSecret = resolveClientSecret();
        if (clientId == null || clientId.isBlank() || clientSecret == null || clientSecret.isBlank()) {
            throw new IllegalStateException("Google Drive Client ID와 Client Secret이 설정되지 않았습니다.");
        }
    }

    private String resolveClientId() {
        return getSetting(KEY_CLIENT_ID)
                .filter(s -> !s.isBlank())
                .orElseGet(() -> appProperties.google() != null ? appProperties.google().clientId() : "");
    }

    private String resolveClientSecret() {
        return getSetting(KEY_CLIENT_SECRET)
                .filter(s -> !s.isBlank())
                .orElseGet(() -> appProperties.google() != null ? appProperties.google().clientSecret() : "");
    }

    private String resolveRedirectUri() {
        return getSetting(KEY_REDIRECT_URI)
                .filter(s -> !s.isBlank())
                .orElseGet(() -> appProperties.google() != null ? appProperties.google().redirectUri() : "");
    }

    private Optional<String> getSetting(String key) {
        return appSettingRepository.findById(key).map(entity -> {
            String value = entity.getSettingValue();
            if (value == null || value.isBlank()) {
                return null;
            }
            if (entity.isEncrypted()) {
                try {
                    return cryptoService.decryptText(value, SETTINGS_AAD);
                } catch (GeneralSecurityException e) {
                    throw new IllegalStateException("Failed to decrypt setting: " + key, e);
                }
            }
            return value;
        });
    }

    private void saveSetting(String key, String value, boolean encrypt) {
        String storedValue = value;
        if (encrypt) {
            try {
                storedValue = cryptoService.encryptText(value, SETTINGS_AAD);
            } catch (GeneralSecurityException e) {
                throw new IllegalStateException("Failed to encrypt setting: " + key, e);
            }
        }
        final String finalStoredValue = storedValue;
        AppSettingEntity entity = appSettingRepository.findById(key)
                .orElseGet(() -> new AppSettingEntity(key, finalStoredValue, encrypt));
        entity.setSettingValue(finalStoredValue);
        entity.setEncrypted(encrypt);
        appSettingRepository.save(entity);
    }

    private static String maskClientId(String clientId) {
        String trimmed = clientId.trim();
        if (trimmed.length() <= 10) {
            return trimmed.substring(0, Math.min(2, trimmed.length())) + "***";
        }
        return trimmed.substring(0, 6) + "..." + trimmed.substring(trimmed.length() - 4);
    }

    private void cleanupExpiredStates() {
        Instant now = Instant.now();
        pendingStates.entrySet().removeIf(entry -> entry.getValue().expiresAt().isBefore(now));
    }

    public void disconnect() {
        pendingStates.clear();
        tokenRepository.findByProvider(PROVIDER_GOOGLE_DRIVE).ifPresent(tokenRepository::delete);
    }

    private String randomUrlSafeToken(int byteLength) {
        byte[] bytes = new byte[byteLength];
        secureRandom.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static String sha256Base64Url(String value) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(value.getBytes(StandardCharsets.US_ASCII));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }

    private static String urlEncode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private record PendingAuthState(String codeVerifier, Instant expiresAt) {
    }

    public record AuthorizationUrlResult(String authorizationUrl, String state) {
    }

    public record ConnectionStatus(
            boolean connected,
            String rootFolderId,
            String backupFolderId,
            DriveQuotaInfo quota,
            String errorMessage
    ) {
    }

    public record ClientConfigSummary(
            boolean hasClientId,
            boolean hasClientSecret,
            String clientIdMasked,
            String redirectUri,
            String rootFolderId,
            String rootFolderName
    ) {
    }

    public record TestConnectionResult(
            boolean success,
            String message,
            DriveQuotaInfo quota
    ) {
    }
}
