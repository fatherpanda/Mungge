package com.fnthero.manhwacloud.crypto;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.GeneralSecurityException;
import java.util.Base64;
import java.util.UUID;
import org.springframework.stereotype.Service;

/**
 * Provides chunked O(1) memory streaming file encryption/decryption (Google Tink StreamingAead)
 * with atomic temporary-file commit and short-text AEAD helpers (e.g. OAuth tokens).
 */
@Service
public class StreamingCryptoService {

    private static final int BUFFER_SIZE = 256 * 1024; // 256KB streaming buffer
    private static final byte[] EMPTY_AAD = new byte[0];

    private final MasterKeyProvider masterKeyProvider;

    public StreamingCryptoService(MasterKeyProvider masterKeyProvider) {
        this.masterKeyProvider = masterKeyProvider;
    }

    public void encryptFile(Path source, Path target, byte[] associatedData)
            throws IOException, GeneralSecurityException {
        byte[] aad = associatedData != null ? associatedData : EMPTY_AAD;
        ensureParentDir(target);
        Path tempFile = createTempSibling(target);
        boolean moved = false;

        try (InputStream in = Files.newInputStream(source);
             OutputStream rawOut = Files.newOutputStream(tempFile);
             OutputStream encOut = masterKeyProvider.getStreamingAead().newEncryptingStream(rawOut, aad)) {
            copyBuffer(in, encOut);
        } catch (IOException | GeneralSecurityException e) {
            deleteQuietly(tempFile);
            throw e;
        }

        try {
            atomicMove(tempFile, target);
            moved = true;
        } finally {
            if (!moved) {
                deleteQuietly(tempFile);
            }
        }
    }

    public void decryptFile(Path source, Path target, byte[] associatedData)
            throws IOException, GeneralSecurityException {
        try (InputStream rawIn = new BufferedInputStream(Files.newInputStream(source), BUFFER_SIZE)) {
            decryptStream(rawIn, target, associatedData);
        }
    }

    /**
     * Decrypts an encrypted stream directly into an atomic temporary sibling file
     * and commits it to {@code target} only after full AEAD verification at EOF.
     */
    public void decryptStream(InputStream encryptedSource, Path target, byte[] associatedData)
            throws IOException, GeneralSecurityException {
        byte[] aad = associatedData != null ? associatedData : EMPTY_AAD;
        ensureParentDir(target);
        Path tempFile = createTempSibling(target);
        boolean moved = false;

        try (InputStream decIn = masterKeyProvider.getStreamingAead().newDecryptingStream(encryptedSource, aad);
             OutputStream out = new BufferedOutputStream(Files.newOutputStream(tempFile), BUFFER_SIZE)) {
            copyBuffer(decIn, out);
        } catch (GeneralSecurityException e) {
            deleteQuietly(tempFile);
            throw e;
        } catch (IOException e) {
            deleteQuietly(tempFile);
            GeneralSecurityException securityCause = extractSecurityException(e);
            if (securityCause != null) {
                throw securityCause;
            }
            if (isAuthenticationFailureMessage(e.getMessage())) {
                throw new GeneralSecurityException("Ciphertext authentication failed: " + e.getMessage(), e);
            }
            throw e;
        }

        try {
            atomicMove(tempFile, target);
            moved = true;
        } finally {
            if (!moved) {
                deleteQuietly(tempFile);
            }
        }
    }

    public String encryptText(String plain, byte[] associatedData) throws GeneralSecurityException {
        if (plain == null) {
            throw new IllegalArgumentException("Plain text must not be null");
        }
        byte[] aad = associatedData != null ? associatedData : EMPTY_AAD;
        byte[] ciphertext = masterKeyProvider.getAead().encrypt(plain.getBytes(StandardCharsets.UTF_8), aad);
        return Base64.getEncoder().encodeToString(ciphertext);
    }

    public String decryptText(String cipherBase64, byte[] associatedData) throws GeneralSecurityException {
        if (cipherBase64 == null || cipherBase64.isBlank()) {
            throw new IllegalArgumentException("Cipher text must not be null or blank");
        }
        byte[] aad = associatedData != null ? associatedData : EMPTY_AAD;
        final byte[] ciphertext;
        try {
            ciphertext = Base64.getDecoder().decode(cipherBase64.trim());
        } catch (IllegalArgumentException e) {
            throw new GeneralSecurityException("Invalid Base64 ciphertext", e);
        }
        byte[] plaintext = masterKeyProvider.getAead().decrypt(ciphertext, aad);
        return new String(plaintext, StandardCharsets.UTF_8);
    }

    public String currentKeyId() {
        return masterKeyProvider.getKeyId();
    }

    public String hmacSha256Hex(String input, int hexLength) {
        return masterKeyProvider.hmacSha256Hex(input, hexLength);
    }

    private static void copyBuffer(InputStream in, OutputStream out) throws IOException {
        byte[] buffer = new byte[BUFFER_SIZE];
        int bytesRead;
        while ((bytesRead = in.read(buffer)) != -1) {
            out.write(buffer, 0, bytesRead);
        }
    }

    private static void ensureParentDir(Path target) throws IOException {
        Path parent = target.toAbsolutePath().normalize().getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
    }

    private static Path createTempSibling(Path target) {
        Path normalized = target.toAbsolutePath().normalize();
        String tmpName = "." + normalized.getFileName() + "." + UUID.randomUUID() + ".tmp";
        return normalized.resolveSibling(tmpName);
    }

    private static void atomicMove(Path source, Path target) throws IOException {
        try {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static void deleteQuietly(Path path) {
        try {
            Files.deleteIfExists(path);
        } catch (IOException ignored) {
            // Best-effort cleanup of temporary file
        }
    }

    private static GeneralSecurityException extractSecurityException(Throwable t) {
        Throwable cursor = t;
        while (cursor != null) {
            if (cursor instanceof GeneralSecurityException gse) {
                return gse;
            }
            cursor = cursor.getCause();
        }
        return null;
    }

    private static boolean isAuthenticationFailureMessage(String message) {
        if (message == null) {
            return false;
        }
        String lower = message.toLowerCase();
        return lower.contains("no matching key")
                || lower.contains("decryption failed")
                || lower.contains("ciphertext")
                || lower.contains("tag mismatch")
                || lower.contains("invalid header");
    }
}
