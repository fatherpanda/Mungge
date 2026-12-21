package com.fnthero.manhwacloud.api;

import com.fnthero.manhwacloud.domain.ChapterEntity;
import com.fnthero.manhwacloud.domain.ChapterRepository;
import com.fnthero.manhwacloud.domain.LibraryEntity;
import com.fnthero.manhwacloud.domain.LibraryRepository;
import com.fnthero.manhwacloud.domain.SeriesEntity;
import com.fnthero.manhwacloud.domain.SeriesRepository;
import com.fnthero.manhwacloud.domain.VolumeRepository;
import com.fnthero.manhwacloud.ingest.IngestPersistenceHelper;
import com.fnthero.manhwacloud.ingest.KavitaScanService;
import com.fnthero.manhwacloud.security.KavitaApiKey;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
public class KavitaController {

    private static final Pattern WHITESPACE = Pattern.compile("\\s+", Pattern.UNICODE_CHARACTER_CLASS);

    private final KavitaApiKey apiKey;
    private final LibraryRepository libraries;
    private final SeriesRepository series;
    private final VolumeRepository volumes;
    private final ChapterRepository chapters;
    private final IngestPersistenceHelper persistence;
    private final KavitaScanService scans;
    private final KavitaCoverService covers;

    public KavitaController(KavitaApiKey apiKey, LibraryRepository libraries, SeriesRepository series,
            VolumeRepository volumes, ChapterRepository chapters, IngestPersistenceHelper persistence,
            KavitaScanService scans, KavitaCoverService covers) {
        this.apiKey = apiKey;
        this.libraries = libraries;
        this.series = series;
        this.volumes = volumes;
        this.chapters = chapters;
        this.persistence = persistence;
        this.scans = scans;
        this.covers = covers;
    }

    @GetMapping({"/api/Server/server-info", "/api/server/server-info"})
    public Map<String, String> serverInfo() {
        return Map.of("serverName", "manhwa-cloud");
    }

    @GetMapping({"/api/Search/search", "/api/search/search"})
    public SearchResult search(@RequestParam String queryString) {
        String query = searchName(queryString);
        if (query.isEmpty()) {
            return new SearchResult(List.of());
        }
        List<SeriesMatch> matches = series.findAll().stream()
                .filter(entry -> matchNames(entry).stream().anyMatch(name -> name.contains(query)))
                .sorted(Comparator.<SeriesEntity, Boolean>comparing(entry -> !matchNames(entry).contains(query))
                        .thenComparing(SeriesEntity::getId))
                .limit(50)
                .map(SeriesMatch::from)
                .toList();
        return new SearchResult(matches);
    }

    @GetMapping({"/api/Library/libraries", "/api/library/libraries"})
    public List<LibraryResult> libraries() {
        List<LibraryEntity> allLibraries = libraries.findAll();
        Map<Long, List<String>> watchPathsByLibraryId = persistence.getWatchPathsByLibraryIds(allLibraries);
        return allLibraries.stream()
                .map(library -> new LibraryResult(
                        library.getId(),
                        library.getName(),
                        watchPathsByLibraryId.getOrDefault(library.getId(), List.of())
                ))
                .toList();
    }

    @PostMapping({"/api/Library/scan", "/api/library/scan"})
    public ResponseEntity<Void> scanLibrary(@RequestParam @Positive long libraryId) {
        scans.scanLibrary(libraryId);
        return ResponseEntity.ok().build();
    }

    @PostMapping({"/api/Library/scan-folder", "/api/library/scan-folder"})
    public ResponseEntity<Void> scanFolder(@Valid @RequestBody FolderScanRequest request) {
        if (!apiKey.matches(request.apiKey())) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid integration key");
        }
        scans.scanFolder(request.folderPath(), request.abortOnNoSeriesMatch());
        return ResponseEntity.ok().build();
    }

    @PostMapping({"/api/Series/scan", "/api/series/scan"})
    public ResponseEntity<Void> scanSeries(@Valid @RequestBody SeriesScanRequest request) {
        scans.scanSeries(findSeries(request.seriesId()));
        return ResponseEntity.ok().build();
    }

    @GetMapping({"/api/Series/volumes", "/api/series/volumes"})
    @Transactional(readOnly = true)
    public List<VolumeResult> volumes(@RequestParam long seriesId) {
        findSeries(seriesId);
        Map<Long, List<ChapterEntity>> chaptersByVolume = new HashMap<>();
        for (ChapterEntity ch : chapters.findBySeriesIdOrderByChapterNumberAsc(seriesId)) {
            if (ch.getVolumeId() != null) {
                chaptersByVolume.computeIfAbsent(ch.getVolumeId(), k -> new ArrayList<>()).add(ch);
            }
        }
        return volumes.findBySeriesIdOrderByVolumeNumberAsc(seriesId).stream()
                .map(volume -> new VolumeResult(volume.getId(), volume.getCoverPath(), volume.isCoverLocked(),
                        chaptersByVolume.getOrDefault(volume.getId(), List.of()).stream()
                                .map(ChapterResult::from).toList()))
                .toList();
    }

    @PostMapping({"/api/Chapter/update", "/api/chapter/update"})
    @Transactional
    public ResponseEntity<Void> updateChapter(@Valid @RequestBody ChapterUpdateRequest request) {
        ChapterEntity chapter = chapters.findById(request.id())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Chapter not found"));
        if (request.titleName() != null && !request.titleName().isBlank() && !chapter.isTitleLocked()) {
            chapter.setTitle(request.titleName().strip());
        }
        if (request.titleNameLocked() != null) {
            chapter.setTitleLocked(request.titleNameLocked());
        }
        if (request.sortOrder() != null) {
            if (!Double.isFinite(request.sortOrder()) || request.sortOrder() < 0) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid chapter sort order");
            }
            if (!chapter.isSortOrderLocked()) {
                chapter.setChapterNumber(request.sortOrder());
            }
        }
        if (request.sortOrderLocked() != null) {
            chapter.setSortOrderLocked(request.sortOrderLocked());
        }
        return ResponseEntity.ok().build();
    }

    @PostMapping({"/api/Upload/{target:series|volume|chapter}", "/api/upload/{target:series|volume|chapter}"})
    public ResponseEntity<Void> upload(@PathVariable String target, @Valid @RequestBody CoverRequest request) {
        if (request.fileName() != null && !request.fileName().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Send the Base64 cover in url");
        }
        covers.upload(KavitaCoverService.Target.valueOf(target.toUpperCase(Locale.ROOT)),
                request.id(), request.url(), request.lockCover());
        return ResponseEntity.ok().build();
    }

    private SeriesEntity findSeries(long id) {
        return series.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Series not found"));
    }

    private static List<String> matchNames(SeriesEntity entry) {
        return List.of(searchName(entry.getTitle()), searchName(entry.getSourceTitle()),
                searchName(entry.getLocalizedTitle()));
    }

    private static String searchName(String value) {
        return value == null ? "" : WHITESPACE.matcher(value).replaceAll("").toLowerCase(Locale.ROOT);
    }

    public record FolderScanRequest(String apiKey, @NotBlank String folderPath, boolean abortOnNoSeriesMatch) {}

    public record SeriesScanRequest(@Positive long seriesId) {}

    public record ChapterUpdateRequest(@Positive long id, String titleName, Boolean titleNameLocked,
            Double sortOrder, Boolean sortOrderLocked) {}

    public record CoverRequest(@Positive long id, @NotBlank String url, String fileName, boolean lockCover) {}

    public record LibraryResult(long id, String name, List<String> folders) {}

    public record SearchResult(List<SeriesMatch> series) {}

    public record SeriesMatch(long seriesId, long libraryId, String name, String originalName, String localizedName,
            String coverImage, boolean coverImageLocked) {
        private static SeriesMatch from(SeriesEntity entry) {
            return new SeriesMatch(entry.getId(), entry.getLibraryId(), entry.getTitle(),
                    entry.getSourceTitle() != null ? entry.getSourceTitle() : entry.getTitle(),
                    entry.getLocalizedTitle() != null ? entry.getLocalizedTitle() : "",
                    entry.getCoverPath(), entry.isCoverLocked());
        }
    }

    public record VolumeResult(long id, String coverImage, boolean coverImageLocked, List<ChapterResult> chapters) {}

    public record ChapterFile(String fileName) {}

    public record ChapterResult(long id, String number, String range, String title, String titleName,
            boolean titleNameLocked, double sortOrder, boolean sortOrderLocked, String coverImage,
            boolean coverImageLocked, int pages, List<ChapterFile> files) {
        private static ChapterResult from(ChapterEntity chapter) {
            String number = chapter.getChapterNumber().toString();
            return new ChapterResult(chapter.getId(), number, number, chapter.getTitle(), chapter.getTitle(),
                    chapter.isTitleLocked(), chapter.getChapterNumber(), chapter.isSortOrderLocked(),
                    chapter.getCoverPath(), chapter.isCoverLocked(), chapter.getTotalPages(),
                    List.of(new ChapterFile(chapter.getOriginalFilename())));
        }
    }
}
