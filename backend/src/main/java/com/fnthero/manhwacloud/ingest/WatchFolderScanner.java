package com.fnthero.manhwacloud.ingest;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Stream;
import org.springframework.stereotype.Component;

/**
 * Scans watch folders while ignoring hidden/temporary transfer files and
 * requiring two consecutive identical (size, mtime) snapshots before emitting a file as ready.
 */
@Component
public class WatchFolderScanner {

    private static final Set<String> TEMP_EXTENSIONS = Set.of(
            ".part", ".tmp", ".crdownload", ".!qb", ".download"
    );

    private static final Set<String> SUPPORTED_ARCHIVE_EXTENSIONS = Set.of(
            ".cbz", ".zip", ".cbr", ".rar", ".cb7", ".7z"
    );

    private final Map<Path, FileSnapshot> snapshots = new ConcurrentHashMap<>();

    public List<Path> scanReadyFiles(Path watchDir) throws IOException {
        if (watchDir == null || !Files.isDirectory(watchDir)) {
            return List.of();
        }

        List<Path> ready = new ArrayList<>();
        Set<Path> seenThisPass = new HashSet<>();

        try (Stream<Path> stream = Files.walk(watchDir)) {
            List<Path> candidates = stream
                    .filter(Files::isRegularFile)
                    .map(p -> p.toAbsolutePath().normalize())
                    .filter(this::isCandidateArchive)
                    .sorted()
                    .toList();

            for (Path file : candidates) {
                seenThisPass.add(file);
                long size = Files.size(file);
                long mtime = Files.getLastModifiedTime(file).toMillis();
                if (size <= 0L) {
                    continue;
                }

                FileSnapshot current = new FileSnapshot(size, mtime);
                FileSnapshot previous = snapshots.put(file, current);
                if (previous != null && previous.equals(current)) {
                    ready.add(file);
                    snapshots.remove(file);
                }
            }
        }

        // Remove stale entries for files that disappeared under this watchDir
        Path normalizedRoot = watchDir.toAbsolutePath().normalize();
        snapshots.keySet().removeIf(path -> path.startsWith(normalizedRoot) && !seenThisPass.contains(path));

        return ready;
    }

    public List<Path> scanImmediateFiles(Path watchDir) throws IOException {
        List<Path> files = listArchives(watchDir);
        files.forEach(snapshots::remove);
        return files;
    }

    public List<Path> listArchives(Path watchDir) throws IOException {
        if (watchDir == null || !Files.isDirectory(watchDir)) {
            return List.of();
        }
        try (Stream<Path> stream = Files.walk(watchDir)) {
            List<Path> ready = new ArrayList<>();
            List<Path> candidates = stream
                    .filter(Files::isRegularFile)
                    .map(p -> p.toAbsolutePath().normalize())
                    .filter(this::isCandidateArchive)
                    .sorted()
                    .toList();
            for (Path file : candidates) {
                if (Files.size(file) > 0L) {
                    ready.add(file);
                }
            }
            return ready;
        }
    }

    public boolean isCandidateArchive(Path file) {
        if (file == null || file.getFileName() == null) {
            return false;
        }
        for (Path part : file) {
            String segment = part.toString();
            if ("@eaDir".equals(segment) || segment.startsWith(".")) {
                return false;
            }
        }
        String name = file.getFileName().toString();
        String lower = name.toLowerCase(Locale.ROOT);
        for (String tempExt : TEMP_EXTENSIONS) {
            if (lower.endsWith(tempExt)) {
                return false;
            }
        }
        for (String archiveExt : SUPPORTED_ARCHIVE_EXTENSIONS) {
            if (lower.endsWith(archiveExt)) {
                return true;
            }
        }
        return false;
    }

    private record FileSnapshot(long size, long lastModifiedMillis) {
    }
}
