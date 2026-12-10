package com.fnthero.manhwacloud.ingest;

import com.fnthero.manhwacloud.domain.IngestJobRepository;
import com.fnthero.manhwacloud.domain.LibraryRepository;
import com.fnthero.manhwacloud.domain.SeriesEntity;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class KavitaScanService {

    private static final Logger log = LoggerFactory.getLogger(KavitaScanService.class);

    private final LibraryRepository libraries;
    private final IngestJobRepository jobs;
    private final IngestPersistenceHelper persistence;
    private final IngestWorkerService worker;
    private final Set<Scan> pending = ConcurrentHashMap.newKeySet();
    private final ThreadPoolExecutor executor = new ThreadPoolExecutor(1, 1, 0L, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(64), runnable -> new Thread(runnable, "manhwa-kavita-scan"));

    public KavitaScanService(LibraryRepository libraries, IngestJobRepository jobs,
            IngestPersistenceHelper persistence, IngestWorkerService worker) {
        this.libraries = libraries;
        this.jobs = jobs;
        this.persistence = persistence;
        this.worker = worker;
    }

    public void scanLibrary(long libraryId) {
        if (!libraries.existsById(libraryId)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Library not found");
        }
        enqueue(new Scan(libraryId, List.of()));
    }

    public void scanSeries(SeriesEntity series) {
        List<String> roots = persistence.getWatchPaths(persistence.getLibrary(series.getLibraryId()));
        List<Path> directories = seriesDirectories(series).stream()
                .filter(path -> IngestWorkerService.isWatchedDirectory(path, roots))
                .toList();
        enqueue(new Scan(series.getLibraryId(), directories));
    }

    public void scanFolder(String folderPath, boolean abortOnNoSeriesMatch) {
        Path folder;
        try {
            folder = Path.of(folderPath);
        } catch (InvalidPathException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid folder path");
        }
        if (!folder.isAbsolute() || !folder.equals(folder.normalize())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Use a normalized absolute folder path");
        }

        libraries.findAll().stream()
                .flatMap(library -> persistence.getWatchPaths(library).stream()
                        .filter(root -> IngestWorkerService.isWatchedDirectory(folder, List.of(root)))
                        .map(root -> new WatchedRoot(library.getId(), Path.of(root).getNameCount())))
                .max(Comparator.comparingInt(WatchedRoot::depth))
                .filter(root -> !abortOnNoSeriesMatch || hasSeriesInFolder(root.libraryId(), folder))
                .ifPresent(root -> enqueue(new Scan(root.libraryId(), List.of(folder))));
    }

    private boolean hasSeriesInFolder(long libraryId, Path folder) {
        return persistence.findChaptersByLibraryId(libraryId).stream()
                .map(chapter -> chapter.getSeriesId())
                .distinct()
                .filter(seriesId -> jobs.findSourcePathsForSeries(seriesId).stream()
                        .map(KavitaScanService::sourceDirectory).anyMatch(folder::equals))
                .limit(2).count() == 1;
    }

    private List<Path> seriesDirectories(SeriesEntity series) {
        if (series.getWebtoonFolderPath() != null) {
            return List.of(Path.of(series.getWebtoonFolderPath()).toAbsolutePath().normalize());
        }
        return jobs.findSourcePathsForSeries(series.getId()).stream()
                .flatMap(source -> Stream.ofNullable(sourceDirectory(source)))
                .distinct().sorted().toList();
    }

    private static Path sourceDirectory(String sourcePath) {
        return sourcePath == null ? null : Path.of(sourcePath).toAbsolutePath().normalize().getParent();
    }

    private void enqueue(Scan scan) {
        if (!pending.add(scan)) {
            return;
        }
        try {
            executor.execute(() -> {
                pending.remove(scan);
                try {
                    if (scan.directories().isEmpty()) {
                        worker.scanAndIngestLibraryImmediate(scan.libraryId());
                    } else {
                        worker.scanWatchedDirectories(scan.libraryId(), scan.directories());
                    }
                } catch (IOException | RuntimeException e) {
                    log.warn("Kavita scan failed for library {}", scan.libraryId(), e);
                }
            });
        } catch (RejectedExecutionException e) {
            pending.remove(scan);
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Scan queue is full");
        }
    }

    @PreDestroy
    public void shutdown() {
        executor.shutdownNow();
    }

    private record WatchedRoot(long libraryId, int depth) {
    }

    private record Scan(long libraryId, List<Path> directories) {
    }
}
