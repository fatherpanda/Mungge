package com.fnthero.manhwacloud.archive;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.stereotype.Component;

/**
 * Safe ProcessBuilder wrapper around official 7-Zip (`7zz`) and `unrar` for
 * .cb7, .7z, .cbr, and .rar archives (ARM64/AMD64 compatible, no shell invocation,
 * `--` option terminator, 60s timeout, destroyForcibly, symlink & Zip Bomb checks).
 */
@Component
public class ExternalCliArchiveReader implements ArchiveReader {

    private static final ConcurrentHashMap<String, Boolean> BINARY_AVAILABILITY_CACHE = new ConcurrentHashMap<>();

    private final String sevenZipBinary;
    private final String unrarBinary;

    public ExternalCliArchiveReader() {
        this("7zz", "unrar");
    }

    public ExternalCliArchiveReader(String sevenZipBinary, String unrarBinary) {
        this.sevenZipBinary = sevenZipBinary;
        this.unrarBinary = unrarBinary;
    }

    @Override
    public boolean supports(Path archivePath) {
        if (archivePath == null) {
            return false;
        }
        String name = archivePath.getFileName().toString().toLowerCase(Locale.ROOT);
        return name.endsWith(".cb7") || name.endsWith(".7z")
                || name.endsWith(".cbr") || name.endsWith(".rar");
    }

    @Override
    public List<ArchiveEntryInfo> listImageEntries(Path archivePath) throws IOException {
        List<RawCliEntry> rawEntries = listRawEntriesWith7zz(archivePath);
        List<ArchiveEntryInfo> images = new ArrayList<>();
        long totalUncompressed = 0L;

        for (RawCliEntry entry : rawEntries) {
            ArchiveLimits.validateSafeEntryName(entry.path());
            if (entry.isSymlink()) {
                throw new IOException("Symbolic link entry is forbidden in archive: " + entry.path());
            }
            if (entry.isFolder()) {
                continue;
            }
            totalUncompressed += Math.max(0L, entry.size());
            if (totalUncompressed > ArchiveLimits.MAX_TOTAL_UNCOMPRESSED_BYTES) {
                throw new IOException("Archive exceeds maximum total uncompressed size of 2GB");
            }
            if (ArchiveLimits.isImageEntry(entry.path())) {
                images.add(new ArchiveEntryInfo(entry.path(), entry.size()));
                if (images.size() > ArchiveLimits.MAX_PAGES) {
                    throw new IOException("Archive exceeds maximum page limit of " + ArchiveLimits.MAX_PAGES);
                }
            }
        }

        images.sort(Comparator.comparing(ArchiveEntryInfo::entryName, NaturalFilenameComparator.INSTANCE));
        return images;
    }

    @Override
    public void extractEntry(Path archivePath, String entryName, OutputStream out) throws IOException {
        ArchiveLimits.validateSafeEntryName(entryName);
        String absPath = archivePath.toAbsolutePath().normalize().toString();

        List<String> command = isRarArchive(archivePath) && !isBinaryAvailable(sevenZipBinary)
                ? List.of(unrarBinary, "p", "-inul", "--", absPath, entryName)
                : List.of(sevenZipBinary, "e", "-so", "-y", "--", absPath, entryName);

        runExtractionCommand(command, out, ArchiveLimits.MAX_SINGLE_PAGE_BYTES);
    }

    @Override
    public Optional<byte[]> readComicInfoXml(Path archivePath) throws IOException {
        List<RawCliEntry> rawEntries = listRawEntriesWith7zz(archivePath);
        for (RawCliEntry entry : rawEntries) {
            ArchiveLimits.validateSafeEntryName(entry.path());
            if (entry.isSymlink()) {
                throw new IOException("Symbolic link entry is forbidden in archive: " + entry.path());
            }
            if (!entry.isFolder() && ArchiveLimits.isComicInfoXml(entry.path())) {
                ByteArrayOutputStream baos = new ByteArrayOutputStream();
                String absPath = archivePath.toAbsolutePath().normalize().toString();
                List<String> command = List.of(sevenZipBinary, "e", "-so", "-y", "--", absPath, entry.path());
                runExtractionCommand(command, baos, ArchiveLimits.MAX_COMIC_INFO_BYTES);
                return Optional.of(baos.toByteArray());
            }
        }
        return Optional.empty();
    }

    private List<RawCliEntry> listRawEntriesWith7zz(Path archivePath) throws IOException {
        String absPath = archivePath.toAbsolutePath().normalize().toString();
        ProcessBuilder pb = new ProcessBuilder(sevenZipBinary, "l", "-slt", "-ba", "--", absPath);
        pb.redirectErrorStream(true);

        Process process = pb.start();
        AtomicBoolean timedOut = new AtomicBoolean(false);
        Thread watchdog = startTimeoutWatchdog(process, ArchiveLimits.CLI_TIMEOUT_SECONDS, timedOut);
        List<String> lines = new ArrayList<>();
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                lines.add(line);
            }
            if (timedOut.get()) {
                throw new IOException("External archive command timed out after "
                        + ArchiveLimits.CLI_TIMEOUT_SECONDS + "s: " + sevenZipBinary + " list");
            }
            awaitProcess(process, sevenZipBinary + " list");
        } catch (IOException e) {
            if (timedOut.get()) {
                throw new IOException("External archive command timed out after "
                        + ArchiveLimits.CLI_TIMEOUT_SECONDS + "s: " + sevenZipBinary + " list", e);
            }
            throw e;
        } finally {
            watchdog.interrupt();
            if (process.isAlive()) {
                process.destroyForcibly();
            }
        }

        return parseSevenZipSltOutput(lines);
    }

    static List<RawCliEntry> parseSevenZipSltOutput(List<String> lines) {
        List<RawCliEntry> result = new ArrayList<>();
        String currentPath = null;
        long currentSize = 0L;
        boolean currentFolder = false;
        boolean currentSymlink = false;

        for (String rawLine : lines) {
            String line = rawLine.trim();
            if (line.isEmpty()) {
                if (currentPath != null) {
                    result.add(new RawCliEntry(currentPath, currentSize, currentFolder, currentSymlink));
                    currentPath = null;
                    currentSize = 0L;
                    currentFolder = false;
                    currentSymlink = false;
                }
                continue;
            }
            if (line.startsWith("Path = ")) {
                currentPath = line.substring("Path = ".length());
            } else if (line.startsWith("Size = ")) {
                String sizeStr = line.substring("Size = ".length()).trim();
                if (!sizeStr.isEmpty()) {
                    try {
                        currentSize = Long.parseLong(sizeStr);
                    } catch (NumberFormatException ignored) {
                        currentSize = 0L;
                    }
                }
            } else if (line.startsWith("Folder = ")) {
                currentFolder = "+".equals(line.substring("Folder = ".length()).trim());
            } else if (line.startsWith("Symbolic Link = ")) {
                if (!line.substring("Symbolic Link = ".length()).trim().isEmpty()) {
                    currentSymlink = true;
                }
            } else if (line.startsWith("Attributes = ")) {
                String attrs = line.substring("Attributes = ".length()).trim();
                if (attrs.contains("l") || attrs.startsWith("L")) {
                    currentSymlink = true;
                }
            } else if (line.startsWith("Mode = ")) {
                String mode = line.substring("Mode = ".length()).trim();
                if (mode.startsWith("l")) {
                    currentSymlink = true;
                }
            }
        }
        if (currentPath != null) {
            result.add(new RawCliEntry(currentPath, currentSize, currentFolder, currentSymlink));
        }
        return result;
    }

    private static void runExtractionCommand(List<String> command, OutputStream out, long maxBytes) throws IOException {
        ProcessBuilder pb = new ProcessBuilder(command);
        pb.redirectError(ProcessBuilder.Redirect.DISCARD);
        Process process = pb.start();
        AtomicBoolean timedOut = new AtomicBoolean(false);
        Thread watchdog = startTimeoutWatchdog(process, ArchiveLimits.CLI_TIMEOUT_SECONDS, timedOut);
        String label = command.get(0) + " extract";
        try (InputStream in = process.getInputStream()) {
            ArchiveLimits.copyWithLimit(in, out, maxBytes);
            if (timedOut.get()) {
                throw new IOException("External archive command timed out after "
                        + ArchiveLimits.CLI_TIMEOUT_SECONDS + "s: " + label);
            }
            awaitProcess(process, label);
        } catch (IOException e) {
            if (timedOut.get()) {
                throw new IOException("External archive command timed out after "
                        + ArchiveLimits.CLI_TIMEOUT_SECONDS + "s: " + label, e);
            }
            throw e;
        } finally {
            watchdog.interrupt();
            if (process.isAlive()) {
                process.destroyForcibly();
            }
        }
    }

    private static Thread startTimeoutWatchdog(Process process, long timeoutSeconds, AtomicBoolean timedOut) {
        return Thread.ofVirtual().name("manhwa-cli-timeout").start(() -> {
            try {
                if (!process.waitFor(timeoutSeconds, TimeUnit.SECONDS)) {
                    timedOut.set(true);
                    process.destroyForcibly();
                }
            } catch (InterruptedException ignored) {
                // Cancelled before timeout
            }
        });
    }

    private static void awaitProcess(Process process, String label) throws IOException {
        try {
            boolean finished = process.waitFor(ArchiveLimits.CLI_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            if (!finished) {
                process.destroyForcibly();
                throw new IOException("External archive command timed out after "
                        + ArchiveLimits.CLI_TIMEOUT_SECONDS + "s: " + label);
            }
            if (process.exitValue() != 0) {
                throw new IOException("External archive command failed with exit code "
                        + process.exitValue() + ": " + label);
            }
        } catch (InterruptedException e) {
            process.destroyForcibly();
            Thread.currentThread().interrupt();
            throw new IOException("External archive command interrupted: " + label, e);
        }
    }

    private static boolean isRarArchive(Path archivePath) {
        String name = archivePath.getFileName().toString().toLowerCase(Locale.ROOT);
        return name.endsWith(".cbr") || name.endsWith(".rar");
    }

    private static boolean isBinaryAvailable(String binary) {
        if (binary == null || binary.isBlank()) {
            return false;
        }
        return BINARY_AVAILABILITY_CACHE.computeIfAbsent(binary, ExternalCliArchiveReader::probeBinary);
    }

    private static boolean probeBinary(String binary) {
        try {
            Process p = new ProcessBuilder(binary, "i")
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .redirectError(ProcessBuilder.Redirect.DISCARD)
                    .start();
            boolean finished = p.waitFor(5, TimeUnit.SECONDS);
            if (!finished) {
                p.destroyForcibly();
                return false;
            }
            return p.exitValue() == 0;
        } catch (IOException | InterruptedException e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            return false;
        }
    }

    record RawCliEntry(String path, long size, boolean isFolder, boolean isSymlink) {
    }
}
