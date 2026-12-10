package com.fnthero.manhwacloud.archive;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Locale;
import java.util.Set;

/**
 * Shared safety limits and entry validation helpers for archive readers
 * (Zip Bomb protection, Path Traversal prevention, image filtering).
 */
public final class ArchiveLimits {

    public static final int MAX_PAGES = 2_000;
    public static final long MAX_TOTAL_UNCOMPRESSED_BYTES = 2L * 1024 * 1024 * 1024; // 2GB
    public static final long MAX_SINGLE_PAGE_BYTES = 50L * 1024 * 1024; // 50MB
    public static final long MAX_COMIC_INFO_BYTES = 1024 * 1024; // 1MB
    public static final long CLI_TIMEOUT_SECONDS = 60L;

    private static final Set<String> IMAGE_EXTENSIONS = Set.of(
            ".jpg", ".jpeg", ".png", ".webp", ".gif", ".bmp", ".avif"
    );

    private ArchiveLimits() {
    }

    public static void validateSafeEntryName(String rawName) throws IOException {
        if (rawName == null || rawName.isBlank()) {
            throw new IOException("Archive entry name is blank");
        }
        if (rawName.indexOf('\0') >= 0) {
            throw new IOException("Null byte detected in archive entry name");
        }
        String normalized = rawName.replace('\\', '/');
        if (normalized.startsWith("/") || normalized.matches("^[A-Za-z]:/.*")) {
            throw new IOException("Absolute path detected in archive entry: " + rawName);
        }
        String[] segments = normalized.split("/");
        for (String segment : segments) {
            if ("..".equals(segment)) {
                throw new IOException("Path traversal detected in archive entry: " + rawName);
            }
        }
    }

    public static boolean isIgnoredMetadataEntry(String rawName) {
        String normalized = rawName.replace('\\', '/');
        if (normalized.startsWith("__MACOSX/") || normalized.contains("/__MACOSX/")) {
            return true;
        }
        String fileName = normalized.substring(normalized.lastIndexOf('/') + 1);
        return fileName.isEmpty() || fileName.startsWith(".");
    }

    public static boolean isImageEntry(String rawName) {
        if (rawName == null || isIgnoredMetadataEntry(rawName)) {
            return false;
        }
        int dotIdx = rawName.lastIndexOf('.');
        if (dotIdx < 0) {
            return false;
        }
        String ext = rawName.substring(dotIdx).toLowerCase(Locale.ROOT);
        return IMAGE_EXTENSIONS.contains(ext);
    }

    public static boolean isComicInfoXml(String rawName) {
        if (rawName == null || isIgnoredMetadataEntry(rawName)) {
            return false;
        }
        String normalized = rawName.replace('\\', '/');
        String fileName = normalized.substring(normalized.lastIndexOf('/') + 1);
        return "comicinfo.xml".equalsIgnoreCase(fileName);
    }

    public static long copyWithLimit(InputStream in, OutputStream out, long maxBytes) throws IOException {
        byte[] buffer = new byte[64 * 1024];
        long total = 0;
        int read;
        while ((read = in.read(buffer)) != -1) {
            total += read;
            if (total > maxBytes) {
                throw new IOException("Archive entry exceeds maximum allowed uncompressed size: " + maxBytes + " bytes");
            }
            out.write(buffer, 0, read);
        }
        return total;
    }
}
