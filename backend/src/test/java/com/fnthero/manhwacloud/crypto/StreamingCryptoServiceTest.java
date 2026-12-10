package com.fnthero.manhwacloud.crypto;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class StreamingCryptoServiceTest {

    @TempDir
    Path tempDir;

    private StreamingCryptoService cryptoService;
    private String masterKeyBase64;

    @BeforeEach
    void setUp() {
        byte[] keyBytes = new byte[32];
        new SecureRandom().nextBytes(keyBytes);
        masterKeyBase64 = Base64.getEncoder().encodeToString(keyBytes);
        cryptoService = new StreamingCryptoService(new MasterKeyProvider(masterKeyBase64));
    }

    @Test
    void encryptAndDecryptMultiChunkFileMatchesOriginalBytes() throws Exception {
        // 2.5MB exceeds 1MB Tink segment size -> exercises 3 segments
        byte[] original = new byte[(int) (2.5 * 1024 * 1024)];
        new SecureRandom().nextBytes(original);

        Path source = tempDir.resolve("sample.cbz");
        Path encrypted = tempDir.resolve("sample.enc");
        Path decrypted = tempDir.resolve("sample-dec.cbz");
        Files.write(source, original);

        byte[] aad = "chapter:42:uuid-1234".getBytes(StandardCharsets.UTF_8);
        cryptoService.encryptFile(source, encrypted, aad);

        assertThat(Files.exists(encrypted)).isTrue();
        assertThat(Files.readAllBytes(encrypted)).isNotEqualTo(original);

        // Re-derive keyset from the same master key (simulates restart / DR restore)
        StreamingCryptoService restoredService = new StreamingCryptoService(new MasterKeyProvider(masterKeyBase64));
        restoredService.decryptFile(encrypted, decrypted, aad);

        assertThat(Files.readAllBytes(decrypted)).isEqualTo(original);
    }

    @Test
    void singleBitTamperingThrowsGeneralSecurityExceptionAndLeavesNoTempFiles() throws Exception {
        byte[] original = new byte[128 * 1024];
        new SecureRandom().nextBytes(original);

        Path source = tempDir.resolve("book.cbz");
        Path encrypted = tempDir.resolve("book.enc");
        Path decrypted = tempDir.resolve("book-dec.cbz");
        Files.write(source, original);

        byte[] aad = "chapter:99".getBytes(StandardCharsets.UTF_8);
        cryptoService.encryptFile(source, encrypted, aad);

        // Flip 1 bit in the middle of the ciphertext
        byte[] tampered = Files.readAllBytes(encrypted);
        tampered[tampered.length / 2] ^= 0x01;
        Files.write(encrypted, tampered);

        assertThatThrownBy(() -> cryptoService.decryptFile(encrypted, decrypted, aad))
                .isInstanceOf(GeneralSecurityException.class);

        assertThat(Files.exists(decrypted)).isFalse();
        try (Stream<Path> files = Files.list(tempDir)) {
            List<String> tmpFiles = files
                    .map(p -> p.getFileName().toString())
                    .filter(name -> name.endsWith(".tmp"))
                    .toList();
            assertThat(tmpFiles).isEmpty();
        }
    }

    @Test
    void wrongAssociatedDataFailsDecryption() throws Exception {
        Path source = tempDir.resolve("aad.cbz");
        Path encrypted = tempDir.resolve("aad.enc");
        Path decrypted = tempDir.resolve("aad-dec.cbz");
        Files.writeString(source, "secret manga payload");

        cryptoService.encryptFile(source, encrypted, "aad-1".getBytes(StandardCharsets.UTF_8));

        assertThatThrownBy(() ->
                cryptoService.decryptFile(encrypted, decrypted, "aad-2".getBytes(StandardCharsets.UTF_8))
        ).isInstanceOf(GeneralSecurityException.class);
        assertThat(Files.exists(decrypted)).isFalse();
    }

    @Test
    void encryptAndDecryptTextForOAuthTokens() throws Exception {
        String token = "1//0gRefreshTokenExample-SecretValue";
        byte[] aad = "oauth:google_drive".getBytes(StandardCharsets.UTF_8);

        String cipherBase64 = cryptoService.encryptText(token, aad);
        assertThat(cipherBase64).isNotEqualTo(token);
        assertThat(cryptoService.decryptText(cipherBase64, aad)).isEqualTo(token);

        assertThatThrownBy(() ->
                cryptoService.decryptText(cipherBase64, "wrong-aad".getBytes(StandardCharsets.UTF_8))
        ).isInstanceOf(GeneralSecurityException.class);
    }

    @Test
    void masterKeyProviderFailsFastOnMissingOrInvalidLengthKey() {
        assertThatThrownBy(() -> new MasterKeyProvider((String) null))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new MasterKeyProvider("   "))
                .isInstanceOf(IllegalStateException.class);
        String shortKey = Base64.getEncoder().encodeToString(new byte[16]);
        assertThatThrownBy(() -> new MasterKeyProvider(shortKey))
                .isInstanceOf(IllegalStateException.class);
    }
}
