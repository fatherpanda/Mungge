package com.fnthero.manhwacloud.archive;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import net.lingala.zip4j.ZipFile;
import net.lingala.zip4j.model.FileHeader;
import org.springframework.stereotype.Component;

/**
 * Pure Java archive reader for .cbz and .zip files backed by zip4j,
 * enforcing Path Traversal protection, symlink rejection, and Zip Bomb limits.
 */
@Component
public class ZipArchiveReader implements ArchiveReader {

    private static final int UNIX_FILE_TYPE_MASK = 0170000;
    private static final int UNIX_SYMLINK_MODE = 0120000;

    @Override
    public boolean supports(Path archivePath) {
        if (archivePath == null) {
            return false;
        }
        String name = archivePath.getFileName().toString().toLowerCase(Locale.ROOT);
        return name.endsWith(".cbz") || name.endsWith(".zip");
    }

    @Override
    public List<ArchiveEntryInfo> listImageEntries(Path archivePath) throws IOException {
        List<ArchiveEntryInfo> entries = new ArrayList<>();
        long totalUncompressed = 0L;

        try (ZipFile zipFile = new ZipFile(archivePath.toFile())) {
            for (FileHeader header : zipFile.getFileHeaders()) {
                String entryName = header.getFileName();
                ArchiveLimits.validateSafeEntryName(entryName);

                if (isSymlink(header)) {
                    throw new IOException("Symbolic link entry is forbidden in archive: " + entryName);
                }
                if (header.isDirectory()) {
                    continue;
                }

                long uncompressedSize = Math.max(0L, header.getUncompressedSize());
                totalUncompressed += uncompressedSize;
                if (totalUncompressed > ArchiveLimits.MAX_TOTAL_UNCOMPRESSED_BYTES) {
                    throw new IOException("Archive exceeds maximum total uncompressed size of 2GB");
                }

                if (ArchiveLimits.isImageEntry(entryName)) {
                    entries.add(new ArchiveEntryInfo(entryName, uncompressedSize));
                    if (entries.size() > ArchiveLimits.MAX_PAGES) {
                        throw new IOException("Archive exceeds maximum page limit of " + ArchiveLimits.MAX_PAGES);
                    }
                }
            }
        }

        entries.sort(Comparator.comparing(ArchiveEntryInfo::entryName, NaturalFilenameComparator.INSTANCE));
        return entries;
    }

    @Override
    public void extractEntry(Path archivePath, String entryName, OutputStream out) throws IOException {
        ArchiveLimits.validateSafeEntryName(entryName);

        try (ZipFile zipFile = new ZipFile(archivePath.toFile())) {
            FileHeader header = zipFile.getFileHeader(entryName);
            if (header == null) {
                throw new IOException("Entry not found in archive: " + entryName);
            }
            if (isSymlink(header)) {
                throw new IOException("Symbolic link entry is forbidden in archive: " + entryName);
            }
            if (header.isDirectory()) {
                throw new IOException("Cannot extract directory entry: " + entryName);
            }

            if (header.getUncompressedSize() > ArchiveLimits.MAX_SINGLE_PAGE_BYTES) {
                throw new IOException("Archive entry exceeds maximum allowed uncompressed size: "
                        + ArchiveLimits.MAX_SINGLE_PAGE_BYTES + " bytes");
            }

            try (InputStream in = zipFile.getInputStream(header)) {
                ArchiveLimits.copyWithLimit(in, out, ArchiveLimits.MAX_SINGLE_PAGE_BYTES);
            }
        }
    }

    @Override
    public Optional<byte[]> readComicInfoXml(Path archivePath) throws IOException {
        try (ZipFile zipFile = new ZipFile(archivePath.toFile())) {
            for (FileHeader header : zipFile.getFileHeaders()) {
                String entryName = header.getFileName();
                ArchiveLimits.validateSafeEntryName(entryName);
                if (isSymlink(header)) {
                    throw new IOException("Symbolic link entry is forbidden in archive: " + entryName);
                }
                if (!header.isDirectory() && ArchiveLimits.isComicInfoXml(entryName)) {
                    ByteArrayOutputStream baos = new ByteArrayOutputStream();
                    try (InputStream in = zipFile.getInputStream(header)) {
                        ArchiveLimits.copyWithLimit(in, baos, ArchiveLimits.MAX_COMIC_INFO_BYTES);
                    }
                    return Optional.of(baos.toByteArray());
                }
            }
        }
        return Optional.empty();
    }

    private static boolean isSymlink(FileHeader header) {
        byte[] extAttrs = header.getExternalFileAttributes();
        if (extAttrs == null || extAttrs.length < 4) {
            return false;
        }
        int unixMode = ((extAttrs[3] & 0xFF) << 8) | (extAttrs[2] & 0xFF);
        return (unixMode & UNIX_FILE_TYPE_MASK) == UNIX_SYMLINK_MODE;
    }
}
