package com.fnthero.manhwacloud.crypto;

import com.fnthero.manhwacloud.config.AppProperties;
import com.google.crypto.tink.Aead;
import com.google.crypto.tink.InsecureSecretKeyAccess;
import com.google.crypto.tink.KeysetHandle;
import com.google.crypto.tink.RegistryConfiguration;
import com.google.crypto.tink.StreamingAead;
import com.google.crypto.tink.aead.AeadConfig;
import com.google.crypto.tink.aead.AesGcmKey;
import com.google.crypto.tink.aead.AesGcmParameters;
import com.google.crypto.tink.streamingaead.AesGcmHkdfStreamingKey;
import com.google.crypto.tink.streamingaead.AesGcmHkdfStreamingParameters;
import com.google.crypto.tink.streamingaead.StreamingAeadConfig;
import com.google.crypto.tink.subtle.Hkdf;
import com.google.crypto.tink.util.SecretBytes;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Base64;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Validates the Base64-encoded 32-byte master key (fail-fast on boot) and
 * deterministically derives Google Tink StreamingAead (AES256_GCM_HKDF_1MB)
 * and Aead (AES256_GCM) primitives via HKDF-SHA256.
 */
@Component
public class MasterKeyProvider {

    private static final int REQUIRED_KEY_BYTES = 32;
    private static final int STREAMING_SEGMENT_SIZE_BYTES = 1024 * 1024; // 1MB
    private static final int PRIMARY_KEY_ID = 1;
    private static final String KEY_ID_LABEL = "tink-v1-1";
    private static final byte[] HKDF_SALT = "manhwa-cloud-hkdf-salt-v1".getBytes(StandardCharsets.UTF_8);
    private static final byte[] STREAMING_INFO = "manhwa-cloud-streaming-aead-aes256-gcm-hkdf-1mb-v1".getBytes(StandardCharsets.UTF_8);
    private static final byte[] AEAD_INFO = "manhwa-cloud-aead-aes256-gcm-v1".getBytes(StandardCharsets.UTF_8);
    private static final byte[] HMAC_INFO = "manhwa-cloud-hmac-sha256-v1".getBytes(StandardCharsets.UTF_8);

    static {
        try {
            AeadConfig.register();
            StreamingAeadConfig.register();
        } catch (GeneralSecurityException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    private final StreamingAead streamingAead;
    private final Aead aead;
    private final byte[] hmacKeyBytes;

    @Autowired
    public MasterKeyProvider(AppProperties appProperties) {
        this(appProperties.crypto() != null ? appProperties.crypto().masterKey() : null);
    }

    public MasterKeyProvider(String masterKeyBase64) {
        byte[] masterKeyBytes = decodeAndValidate(masterKeyBase64);
        try {
            byte[] streamingIkm = Hkdf.computeHkdf("HMACSHA256", masterKeyBytes, HKDF_SALT, STREAMING_INFO, REQUIRED_KEY_BYTES);
            byte[] aeadKeyBytes = Hkdf.computeHkdf("HMACSHA256", masterKeyBytes, HKDF_SALT, AEAD_INFO, REQUIRED_KEY_BYTES);

            this.streamingAead = buildStreamingAead(streamingIkm);
            this.aead = buildAead(aeadKeyBytes);
            this.hmacKeyBytes = Hkdf.computeHkdf("HMACSHA256", masterKeyBytes, HKDF_SALT, HMAC_INFO, REQUIRED_KEY_BYTES);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Failed to derive Tink cryptographic primitives from master key", e);
        }
    }

    private static byte[] decodeAndValidate(String masterKeyBase64) {
        if (masterKeyBase64 == null || masterKeyBase64.isBlank()) {
            throw new IllegalStateException(
                    "MANHWA_MASTER_KEY (manhwa.crypto.master-key) is missing. "
                            + "Provide a Base64-encoded 32-byte key (e.g. `openssl rand -base64 32`)."
            );
        }
        final byte[] decoded;
        try {
            decoded = Base64.getDecoder().decode(masterKeyBase64.trim());
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("MANHWA_MASTER_KEY is not valid Base64", e);
        }
        if (decoded.length != REQUIRED_KEY_BYTES) {
            throw new IllegalStateException(
                    "MANHWA_MASTER_KEY must decode to exactly 32 bytes (256 bits), but got " + decoded.length + " bytes"
            );
        }
        return decoded;
    }

    private static StreamingAead buildStreamingAead(byte[] streamingIkm) throws GeneralSecurityException {
        AesGcmHkdfStreamingParameters parameters = AesGcmHkdfStreamingParameters.builder()
                .setKeySizeBytes(REQUIRED_KEY_BYTES)
                .setDerivedAesGcmKeySizeBytes(REQUIRED_KEY_BYTES)
                .setHkdfHashType(AesGcmHkdfStreamingParameters.HashType.SHA256)
                .setCiphertextSegmentSizeBytes(STREAMING_SEGMENT_SIZE_BYTES)
                .build();

        AesGcmHkdfStreamingKey key = AesGcmHkdfStreamingKey.create(
                parameters,
                SecretBytes.copyFrom(streamingIkm, InsecureSecretKeyAccess.get())
        );

        KeysetHandle handle = KeysetHandle.newBuilder()
                .addEntry(KeysetHandle.importKey(key).withFixedId(PRIMARY_KEY_ID).makePrimary())
                .build();

        return handle.getPrimitive(RegistryConfiguration.get(), StreamingAead.class);
    }

    private static Aead buildAead(byte[] aeadKeyBytes) throws GeneralSecurityException {
        AesGcmParameters parameters = AesGcmParameters.builder()
                .setKeySizeBytes(REQUIRED_KEY_BYTES)
                .setIvSizeBytes(12)
                .setTagSizeBytes(16)
                .setVariant(AesGcmParameters.Variant.TINK)
                .build();

        AesGcmKey key = AesGcmKey.builder()
                .setParameters(parameters)
                .setKeyBytes(SecretBytes.copyFrom(aeadKeyBytes, InsecureSecretKeyAccess.get()))
                .setIdRequirement(PRIMARY_KEY_ID)
                .build();

        KeysetHandle handle = KeysetHandle.newBuilder()
                .addEntry(KeysetHandle.importKey(key).withFixedId(PRIMARY_KEY_ID).makePrimary())
                .build();

        return handle.getPrimitive(RegistryConfiguration.get(), Aead.class);
    }

    public StreamingAead getStreamingAead() {
        return streamingAead;
    }

    public Aead getAead() {
        return aead;
    }

    public String getKeyId() {
        return KEY_ID_LABEL;
    }

    public String hmacSha256Hex(String input, int hexLength) {
        if (input == null) {
            throw new IllegalArgumentException("Input must not be null");
        }
        if (hexLength <= 0 || hexLength > 64) {
            throw new IllegalArgumentException("hexLength must be between 1 and 64, got: " + hexLength);
        }
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(hmacKeyBytes, "HmacSHA256"));
            byte[] digest = mac.doFinal(input.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest).substring(0, hexLength);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Failed to compute HMAC-SHA256", e);
        }
    }
}
