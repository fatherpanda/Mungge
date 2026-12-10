package com.fnthero.manhwacloud.api;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fnthero.manhwacloud.config.DataDirectoryInitializer;
import com.fnthero.manhwacloud.domain.ChapterEntity;
import com.fnthero.manhwacloud.domain.ChapterRepository;
import com.fnthero.manhwacloud.domain.CollectionEntity;
import com.fnthero.manhwacloud.domain.CollectionRepository;
import com.fnthero.manhwacloud.domain.CollectionSeriesEntity;
import com.fnthero.manhwacloud.domain.CollectionSeriesId;
import com.fnthero.manhwacloud.domain.CollectionSeriesRepository;
import com.fnthero.manhwacloud.domain.IngestJobEntity;
import com.fnthero.manhwacloud.domain.IngestJobRepository;
import com.fnthero.manhwacloud.domain.LibraryEntity;
import com.fnthero.manhwacloud.domain.LibraryFolderEntity;
import com.fnthero.manhwacloud.domain.LibraryFolderRepository;
import com.fnthero.manhwacloud.domain.LibraryRepository;
import com.fnthero.manhwacloud.domain.PageBookmarkEntity;
import com.fnthero.manhwacloud.domain.PageBookmarkRepository;
import com.fnthero.manhwacloud.domain.SeriesEntity;
import com.fnthero.manhwacloud.domain.SeriesRepository;
import com.fnthero.manhwacloud.domain.UserEntity;
import com.fnthero.manhwacloud.domain.UserRepository;
import com.fnthero.manhwacloud.domain.VolumeEntity;
import com.fnthero.manhwacloud.domain.VolumeRepository;
import com.fnthero.manhwacloud.domain.WantToReadEntity;
import com.fnthero.manhwacloud.domain.WantToReadId;
import com.fnthero.manhwacloud.domain.WantToReadRepository;
import com.fnthero.manhwacloud.security.JwtTokenService;
import jakarta.servlet.http.Cookie;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class P2PerformanceAndCleanupTest {

    @TempDir
    static Path tempDataDir;

    @DynamicPropertySource
    static void registerProperties(DynamicPropertyRegistry registry) {
        DataDirectoryInitializer.ensureDirectories(tempDataDir);
        registry.add("manhwa.data-dir", () -> tempDataDir.toAbsolutePath().toString());
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private LibraryRepository libraryRepository;

    @Autowired
    private LibraryFolderRepository libraryFolderRepository;

    @Autowired
    private SeriesRepository seriesRepository;

    @Autowired
    private VolumeRepository volumeRepository;

    @Autowired
    private ChapterRepository chapterRepository;

    @Autowired
    private IngestJobRepository ingestJobRepository;

    @Autowired
    private WantToReadRepository wantToReadRepository;

    @Autowired
    private PageBookmarkRepository bookmarkRepository;

    @Autowired
    private CollectionRepository collectionRepository;

    @Autowired
    private CollectionSeriesRepository collectionSeriesRepository;

    @Autowired
    private UserRepository userRepository;

    private Cookie adminCookie;
    private long adminUserId;

    @BeforeEach
    void setUp() throws Exception {
        collectionSeriesRepository.deleteAll();
        collectionRepository.deleteAll();
        bookmarkRepository.deleteAll();
        wantToReadRepository.deleteAll();
        ingestJobRepository.deleteAll();
        chapterRepository.deleteAll();
        volumeRepository.deleteAll();
        seriesRepository.deleteAll();
        libraryFolderRepository.deleteAll();
        libraryRepository.deleteAll();

        mockMvc.perform(post("/api/auth/setup")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"p2admin\",\"password\":\"supersecret123\"}"));

        MvcResult loginResult = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"p2admin\",\"password\":\"supersecret123\"}"))
                .andExpect(status().isOk())
                .andReturn();

        adminCookie = loginResult.getResponse().getCookie(JwtTokenService.AUTH_COOKIE_NAME);
        UserEntity admin = userRepository.findByUsername("p2admin").orElseThrow();
        adminUserId = admin.getId();
    }

    @Test
    void listIngestJobsAppliesDefaultLimitAndClampsBounds() throws Exception {
        LibraryEntity library = createLibrary("IngestLib", null);
        Instant base = Instant.parse("2026-01-01T00:00:00Z");
        List<IngestJobEntity> jobs = new ArrayList<>();
        for (int i = 1; i <= 205; i++) {
            IngestJobEntity job = new IngestJobEntity();
            job.setLibraryId(library.getId());
            job.setSourcePath("/watch/file-" + i + ".cbz");
            job.setOriginalFilename("file-" + i + ".cbz");
            job.setStatus("DONE");
            job.setCreatedAt(base.plusSeconds(i).toString());
            jobs.add(job);
        }
        ingestJobRepository.saveAll(jobs);

        // Default limit = 200, newest first
        mockMvc.perform(get("/api/admin/ingest/jobs").cookie(adminCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(200)))
                .andExpect(jsonPath("$[0].sourceFilename").value("file-205.cbz"))
                .andExpect(jsonPath("$[199].sourceFilename").value("file-6.cbz"));

        // Explicit limit = 3
        mockMvc.perform(get("/api/admin/ingest/jobs").param("limit", "3").cookie(adminCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(3)))
                .andExpect(jsonPath("$[0].sourceFilename").value("file-205.cbz"))
                .andExpect(jsonPath("$[2].sourceFilename").value("file-203.cbz"));

        // Lower bound clamped to 1
        mockMvc.perform(get("/api/admin/ingest/jobs").param("limit", "0").cookie(adminCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].sourceFilename").value("file-205.cbz"));

        mockMvc.perform(get("/api/admin/ingest/jobs").param("limit", "-50").cookie(adminCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)));

        // Upper bound clamped to 1000 (returns all 205 without error)
        mockMvc.perform(get("/api/admin/ingest/jobs").param("limit", "5000").cookie(adminCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(205)))
                .andExpect(jsonPath("$[204].sourceFilename").value("file-1.cbz"));
    }

    @Test
    void getSeriesDetailGroupsChaptersByVolumeInOrder() throws Exception {
        LibraryEntity library = createLibrary("SeriesLib", null);
        SeriesEntity series = createSeries(library.getId(), "Dragon Chronicle");
        VolumeEntity vol1 = createVolume(series.getId(), 1.0, "Vol 1");
        VolumeEntity vol2 = createVolume(series.getId(), 2.0, "Vol 2");
        VolumeEntity vol3 = createVolume(series.getId(), 3.0, "Vol 3 Empty");

        createChapter(library.getId(), series.getId(), vol1.getId(), 2.0, "Ch 2");
        createChapter(library.getId(), series.getId(), vol1.getId(), 1.0, "Ch 1");
        createChapter(library.getId(), series.getId(), vol2.getId(), 4.0, "Ch 4");
        createChapter(library.getId(), series.getId(), vol2.getId(), 3.0, "Ch 3");

        mockMvc.perform(get("/api/series/{id}", series.getId()).cookie(adminCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.series.title").value("Dragon Chronicle"))
                .andExpect(jsonPath("$.series.totalChapters").value(4))
                .andExpect(jsonPath("$.chapters", hasSize(4)))
                .andExpect(jsonPath("$.chapters[*].title", contains("Ch 1", "Ch 2", "Ch 3", "Ch 4")))
                .andExpect(jsonPath("$.volumes", hasSize(3)))
                .andExpect(jsonPath("$.volumes[0].id").value(vol1.getId()))
                .andExpect(jsonPath("$.volumes[0].chapters[*].title", contains("Ch 1", "Ch 2")))
                .andExpect(jsonPath("$.volumes[1].id").value(vol2.getId()))
                .andExpect(jsonPath("$.volumes[1].chapters[*].title", contains("Ch 3", "Ch 4")))
                .andExpect(jsonPath("$.volumes[2].id").value(vol3.getId()))
                .andExpect(jsonPath("$.volumes[2].chapters", hasSize(0)));
    }

    @Test
    void userExtrasBatchQueriesReturnConsistentWantToReadBookmarksAndCollections() throws Exception {
        LibraryEntity library = createLibrary("ExtrasLib", null);
        SeriesEntity s1 = createSeries(library.getId(), "Alpha");
        SeriesEntity s2 = createSeries(library.getId(), "Beta");
        VolumeEntity v1 = createVolume(s1.getId(), 1.0, "Vol 1");
        VolumeEntity v2 = createVolume(s2.getId(), 1.0, "Vol 1");
        ChapterEntity c1 = createChapter(library.getId(), s1.getId(), v1.getId(), 1.0, "Alpha Ch 1");
        ChapterEntity c2 = createChapter(library.getId(), s2.getId(), v2.getId(), 1.0, "Beta Ch 1");

        // Want-to-read (ordered by createdAt desc)
        WantToReadEntity w1 = new WantToReadEntity();
        w1.setId(new WantToReadId(adminUserId, s1.getId()));
        w1.setCreatedAt("2026-01-01T00:00:01Z");
        WantToReadEntity w2 = new WantToReadEntity();
        w2.setId(new WantToReadId(adminUserId, s2.getId()));
        w2.setCreatedAt("2026-01-01T00:00:05Z");
        wantToReadRepository.saveAll(List.of(w1, w2));

        mockMvc.perform(get("/api/want-to-read").cookie(adminCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(2)))
                .andExpect(jsonPath("$[*].title", contains("Beta", "Alpha")));

        // Bookmarks
        PageBookmarkEntity b1 = new PageBookmarkEntity();
        b1.setUserId(adminUserId);
        b1.setChapterId(c1.getId());
        b1.setPageNumber(5);
        b1.setLabel("Fight scene");
        b1.setCreatedAt("2026-01-02T00:00:01Z");
        PageBookmarkEntity b2 = new PageBookmarkEntity();
        b2.setUserId(adminUserId);
        b2.setChapterId(c2.getId());
        b2.setPageNumber(12);
        b2.setLabel("Cliffhanger");
        b2.setCreatedAt("2026-01-02T00:00:05Z");
        bookmarkRepository.saveAll(List.of(b1, b2));

        mockMvc.perform(get("/api/bookmarks").cookie(adminCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(2)))
                .andExpect(jsonPath("$[0].seriesTitle").value("Beta"))
                .andExpect(jsonPath("$[0].chapterTitle").value("Beta Ch 1"))
                .andExpect(jsonPath("$[0].pageNumber").value(12))
                .andExpect(jsonPath("$[1].seriesTitle").value("Alpha"))
                .andExpect(jsonPath("$[1].chapterTitle").value("Alpha Ch 1"))
                .andExpect(jsonPath("$[1].pageNumber").value(5));

        mockMvc.perform(get("/api/bookmarks").param("chapterId", String.valueOf(c1.getId())).cookie(adminCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].label").value("Fight scene"));

        // Collections
        CollectionEntity col1 = new CollectionEntity();
        col1.setUserId(adminUserId);
        col1.setName("Favorites");
        col1 = collectionRepository.save(col1);

        CollectionEntity col2 = new CollectionEntity();
        col2.setUserId(adminUserId);
        col2.setName("Empty Shelf");
        col2 = collectionRepository.save(col2);

        CollectionSeriesEntity cs1 = new CollectionSeriesEntity();
        cs1.setId(new CollectionSeriesId(col1.getId(), s2.getId()));
        cs1.setSortOrder(1);
        CollectionSeriesEntity cs2 = new CollectionSeriesEntity();
        cs2.setId(new CollectionSeriesId(col1.getId(), s1.getId()));
        cs2.setSortOrder(2);
        collectionSeriesRepository.saveAll(List.of(cs1, cs2));

        mockMvc.perform(get("/api/collections").cookie(adminCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(2)))
                .andExpect(jsonPath("$[0].name").value("Favorites"))
                .andExpect(jsonPath("$[0].seriesCount").value(2))
                .andExpect(jsonPath("$[0].series[*].title", contains("Beta", "Alpha")))
                .andExpect(jsonPath("$[1].name").value("Empty Shelf"))
                .andExpect(jsonPath("$[1].seriesCount").value(0));
    }

    @Test
    void listLibrariesReturnsBatchedSeriesCountsAndFolders() throws Exception {
        LibraryEntity lib1 = createLibrary("Lib One", "/fallback/one");
        LibraryEntity lib2 = createLibrary("Lib Two", "/fallback/two");
        LibraryEntity lib3 = createLibrary("Lib Three", null);

        LibraryFolderEntity f1 = new LibraryFolderEntity();
        f1.setLibraryId(lib1.getId());
        f1.setPath("/watch/a");
        LibraryFolderEntity f2 = new LibraryFolderEntity();
        f2.setLibraryId(lib1.getId());
        f2.setPath("/watch/b");
        libraryFolderRepository.saveAll(List.of(f1, f2));

        createSeries(lib1.getId(), "S1");
        createSeries(lib1.getId(), "S2");
        createSeries(lib2.getId(), "S3");

        mockMvc.perform(get("/api/libraries").cookie(adminCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(3)))
                .andExpect(jsonPath("$[0].name").value("Lib One"))
                .andExpect(jsonPath("$[0].seriesCount").value(2))
                .andExpect(jsonPath("$[0].watchPaths", contains("/watch/a", "/watch/b")))
                .andExpect(jsonPath("$[1].name").value("Lib Two"))
                .andExpect(jsonPath("$[1].seriesCount").value(1))
                .andExpect(jsonPath("$[1].watchPaths", contains("/fallback/two")))
                .andExpect(jsonPath("$[2].name").value("Lib Three"))
                .andExpect(jsonPath("$[2].seriesCount").value(0))
                .andExpect(jsonPath("$[2].watchPaths", hasSize(0)));
    }

    private LibraryEntity createLibrary(String name, String watchPath) {
        LibraryEntity lib = new LibraryEntity();
        lib.setName(name);
        lib.setType("MANGA");
        lib.setGroupingMode("AUTO_SERIES");
        lib.setDefaultStorageType("LOCAL");
        lib.setWatchPath(watchPath);
        return libraryRepository.save(lib);
    }

    private SeriesEntity createSeries(long libraryId, String title) {
        SeriesEntity series = new SeriesEntity();
        series.setLibraryId(libraryId);
        series.setTitle(title);
        series.setSortTitle(title.toLowerCase());
        return seriesRepository.save(series);
    }

    private VolumeEntity createVolume(long seriesId, double number, String name) {
        VolumeEntity vol = new VolumeEntity();
        vol.setSeriesId(seriesId);
        vol.setVolumeNumber(number);
        vol.setName(name);
        return volumeRepository.save(vol);
    }

    private ChapterEntity createChapter(long libraryId, long seriesId, long volumeId, double number, String title) {
        ChapterEntity ch = new ChapterEntity();
        ch.setLibraryId(libraryId);
        ch.setSeriesId(seriesId);
        ch.setVolumeId(volumeId);
        ch.setChapterNumber(number);
        ch.setTitle(title);
        ch.setOriginalFilename(title.replace(" ", "_") + ".cbz");
        ch.setOriginalChecksum("chk-" + title.replace(" ", "_") + "-" + number);
        ch.setFileFormat("CBZ");
        ch.setFileSize(1024L);
        ch.setTotalPages(10);
        ch.setStorageType("LOCAL");
        ch.setCached(true);
        return chapterRepository.save(ch);
    }
}
