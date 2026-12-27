package com.fnthero.manhwacloud.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fnthero.manhwacloud.config.DataDirectoryInitializer;
import com.fnthero.manhwacloud.domain.ChapterEntity;
import com.fnthero.manhwacloud.domain.ChapterRepository;
import com.fnthero.manhwacloud.domain.LibraryEntity;
import com.fnthero.manhwacloud.domain.LibraryRepository;
import com.fnthero.manhwacloud.domain.ReadingProgressEntity;
import com.fnthero.manhwacloud.domain.ReadingProgressId;
import com.fnthero.manhwacloud.domain.ReadingProgressRepository;
import com.fnthero.manhwacloud.domain.SeriesEntity;
import com.fnthero.manhwacloud.domain.SeriesRepository;
import com.fnthero.manhwacloud.domain.SeriesTagRepository;
import com.fnthero.manhwacloud.domain.TagRepository;
import com.fnthero.manhwacloud.domain.UserEntity;
import com.fnthero.manhwacloud.domain.UserRepository;
import com.fnthero.manhwacloud.domain.VolumeEntity;
import com.fnthero.manhwacloud.domain.VolumeRepository;
import com.fnthero.manhwacloud.metadata.SeriesTagService;
import com.fnthero.manhwacloud.security.ContentAccessService;
import com.fnthero.manhwacloud.security.JwtTokenService;
import jakarta.servlet.http.Cookie;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class SmartFilterSqlQueryTest {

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
    private SmartFilterQueryBuilder queryBuilder;

    @Autowired
    private SmartFilterService smartFilterService;

    @Autowired
    private LibraryRepository libraryRepository;

    @Autowired
    private SeriesRepository seriesRepository;

    @Autowired
    private VolumeRepository volumeRepository;

    @Autowired
    private ChapterRepository chapterRepository;

    @Autowired
    private ReadingProgressRepository progressRepository;

    @Autowired
    private SeriesTagRepository seriesTagRepository;

    @Autowired
    private TagRepository tagRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private SeriesTagService seriesTagService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private Cookie adminAuthCookie;
    private Cookie adminXsrfCookie;
    private long adminUserId;

    @BeforeEach
    void setUp() throws Exception {
        jdbcTemplate.update("DELETE FROM user_library_access");
        seriesTagRepository.deleteAll();
        tagRepository.deleteAll();
        progressRepository.deleteAll();
        chapterRepository.deleteAll();
        volumeRepository.deleteAll();
        seriesRepository.deleteAll();
        libraryRepository.deleteAll();
        userRepository.findByUsername("sqlreader").ifPresent(userRepository::delete);

        mockMvc.perform(post("/api/auth/setup")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"sqladmin\",\"password\":\"supersecret123\"}"));

        MvcResult loginResult = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"sqladmin\",\"password\":\"supersecret123\"}"))
                .andExpect(status().isOk())
                .andReturn();

        adminAuthCookie = extractCookieByName(loginResult, JwtTokenService.AUTH_COOKIE_NAME);
        assertThat(adminAuthCookie).isNotNull();

        MvcResult meResult = mockMvc.perform(get("/api/auth/me").cookie(adminAuthCookie))
                .andExpect(status().isOk())
                .andReturn();
        adminXsrfCookie = extractCookieByName(meResult, "XSRF-TOKEN");
        assertThat(adminXsrfCookie).isNotNull();

        adminUserId = userRepository.findByUsername("sqladmin").orElseThrow().getId();
    }

    @Test
    void searchAuthorArtistPublisherTagsStatusAgeAndLibraryFiltering() throws Exception {
        LibraryEntity libA = createLibrary("라이브러리 A");
        LibraryEntity libB = createLibrary("라이브러리 B");

        SeriesEntity s1 = createSeries(libA.getId(), "Alpha Blade", "알파 블레이드", "KimWriter", "ParkArtist",
                "DaumPress", "ONGOING", "EVERYONE");
        seriesTagService.syncSeriesTags(s1.getId(), List.of("Fantasy", "Action"));
        VolumeEntity v1 = createVolume(s1.getId(), 1.0, "Vol 1");
        createChapter(libA.getId(), s1.getId(), v1.getId(), 1.0, "Ch 1", true, "LOCAL");
        createChapter(libA.getId(), s1.getId(), v1.getId(), 2.0, "Ch 2", false, "GDRIVE_ENC");

        SeriesEntity s2 = createSeries(libA.getId(), "Beta Heart", "베타 하트", "LeeWriter", "ChoiArtist",
                "NaverPress", "COMPLETED", "TEEN");
        seriesTagService.syncSeriesTags(s2.getId(), List.of("Romance", "Drama"));
        VolumeEntity v2 = createVolume(s2.getId(), 1.0, "Vol 1");
        createChapter(libA.getId(), s2.getId(), v2.getId(), 1.0, "Ch 1", false, "LOCAL");

        SeriesEntity s3 = createSeries(libB.getId(), "Gamma Night", "감마 나이트", "KimWriter", "JungArtist",
                "KakaoPress", "HIATUS", "ADULT");
        seriesTagService.syncSeriesTags(s3.getId(), List.of("Fantasy", "Horror"));
        VolumeEntity v3 = createVolume(s3.getId(), 1.0, "Vol 1");
        createChapter(libB.getId(), s3.getId(), v3.getId(), 1.0, "Ch 1", false, "LOCAL");

        // Search by title, localized_title, author, artist, publisher, tag (case-insensitive)
        mockMvc.perform(get("/api/series").param("query", "alpha").cookie(adminAuthCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].id").value(s1.getId()))
                .andExpect(jsonPath("$[0].totalChapters").value(2))
                .andExpect(jsonPath("$[0].cloudSyncedChapters").value(1));

        mockMvc.perform(get("/api/series").param("query", "베타 하트").cookie(adminAuthCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].id").value(s2.getId()));

        mockMvc.perform(get("/api/series").param("query", "naverpress").cookie(adminAuthCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].id").value(s2.getId()));

        mockMvc.perform(get("/api/series").param("query", "jungartist").cookie(adminAuthCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].id").value(s3.getId()));

        mockMvc.perform(get("/api/series").param("query", "horror").cookie(adminAuthCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].id").value(s3.getId()));

        // Creator filter matches author OR artist
        mockMvc.perform(get("/api/series").param("creator", "kimwriter").cookie(adminAuthCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(2)));

        mockMvc.perform(get("/api/series").param("creator", "choiartist").cookie(adminAuthCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].id").value(s2.getId()));

        // AND tags filter
        mockMvc.perform(get("/api/series").param("tags", "fantasy,action").cookie(adminAuthCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].id").value(s1.getId()));

        // Multi-value status filter
        mockMvc.perform(get("/api/series").param("statuses", "ONGOING,HIATUS").cookie(adminAuthCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(2)));

        // Access control: restrict user to libA + TEEN max age rating
        mockMvc.perform(post("/api/admin/users")
                        .cookie(adminAuthCookie, adminXsrfCookie)
                        .header("X-XSRF-TOKEN", adminXsrfCookie.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"sqlreader\",\"password\":\"readerpass123\",\"role\":\"USER\",\"maxAgeRating\":\"TEEN\"}"))
                .andExpect(status().isCreated());

        UserEntity reader = userRepository.findByUsername("sqlreader").orElseThrow();
        jdbcTemplate.update("INSERT INTO user_library_access (user_id, library_id) VALUES (?, ?)",
                reader.getId(), libA.getId());

        // Verify SQL count & page queries directly enforce user_library_access + maxAgeRating
        ContentAccessService.AccessContext restrictedAccess =
                new ContentAccessService.AccessContext(false, 1, false, Set.of(libA.getId()));
        assertThat(queryBuilder.countSeries(reader.getId(), restrictedAccess, SmartFilterCriteria.empty()))
                .isEqualTo(2L);

        // Even when requesting libB explicitly, restricted user sees 0
        SmartFilterCriteria libBCriteria = new SmartFilterCriteria(
                libB.getId(), null, List.of(), List.of(), List.of(), "ALL", false, "title"
        );
        assertThat(queryBuilder.countSeries(reader.getId(), restrictedAccess, libBCriteria))
                .isZero();

        // Restricting maxAgeRating to EVERYONE excludes TEEN (s2)
        ContentAccessService.AccessContext everyoneAccess =
                new ContentAccessService.AccessContext(false, 0, false, Set.of(libA.getId()));
        List<SeriesEntity> everyonePage = queryBuilder.findSeriesPage(
                reader.getId(), everyoneAccess, SmartFilterCriteria.empty(), 10, 0
        );
        assertThat(everyonePage).extracting(SeriesEntity::getId).containsExactly(s1.getId());
    }

    @Test
    void sortingAndPaginationHeadersAreAccurate() throws Exception {
        LibraryEntity lib = createLibrary("페이징 테스트");

        SeriesEntity sA = createSeries(lib.getId(), "Alpha", null, null, null, null, "ONGOING", "EVERYONE");
        SeriesEntity sB = createSeries(lib.getId(), "Bravo", null, null, null, null, "ONGOING", "EVERYONE");
        SeriesEntity sC = createSeries(lib.getId(), "Charlie", null, null, null, null, "ONGOING", "EVERYONE");
        SeriesEntity sD = createSeries(lib.getId(), "Delta", null, null, null, null, "ONGOING", "EVERYONE");
        SeriesEntity sE = createSeries(lib.getId(), "Echo", null, null, null, null, "ONGOING", "EVERYONE");

        // Give distinct created_at / updated_at timestamps
        jdbcTemplate.update("UPDATE series SET created_at = ?, updated_at = ? WHERE id = ?",
                "2026-01-01T00:00:00Z", "2026-05-01T00:00:00Z", sA.getId());
        jdbcTemplate.update("UPDATE series SET created_at = ?, updated_at = ? WHERE id = ?",
                "2026-01-02T00:00:00Z", "2026-04-01T00:00:00Z", sB.getId());
        jdbcTemplate.update("UPDATE series SET created_at = ?, updated_at = ? WHERE id = ?",
                "2026-01-03T00:00:00Z", "2026-03-01T00:00:00Z", sC.getId());
        jdbcTemplate.update("UPDATE series SET created_at = ?, updated_at = ? WHERE id = ?",
                "2026-01-04T00:00:00Z", "2026-02-01T00:00:00Z", sD.getId());
        jdbcTemplate.update("UPDATE series SET created_at = ?, updated_at = ? WHERE id = ?",
                "2026-01-05T00:00:00Z", "2026-01-01T00:00:00Z", sE.getId());

        // Chapter counts: sC has 3, sA has 2, sB has 1
        VolumeEntity vC = createVolume(sC.getId(), 1.0, "1권");
        createChapter(lib.getId(), sC.getId(), vC.getId(), 1.0, "C1", false, "LOCAL");
        createChapter(lib.getId(), sC.getId(), vC.getId(), 2.0, "C2", false, "LOCAL");
        createChapter(lib.getId(), sC.getId(), vC.getId(), 3.0, "C3", false, "LOCAL");

        VolumeEntity vA = createVolume(sA.getId(), 1.0, "1권");
        ChapterEntity a1 = createChapter(lib.getId(), sA.getId(), vA.getId(), 1.0, "A1", false, "LOCAL");
        createChapter(lib.getId(), sA.getId(), vA.getId(), 2.0, "A2", false, "LOCAL");

        VolumeEntity vB = createVolume(sB.getId(), 1.0, "1권");
        createChapter(lib.getId(), sB.getId(), vB.getId(), 1.0, "B1", false, "LOCAL");

        // Progress on sA
        ReadingProgressEntity progress = new ReadingProgressEntity();
        progress.setId(new ReadingProgressId(adminUserId, a1.getId()));
        progress.setCurrentPage(5);
        progress.setTotalPages(20);
        progress.setLastReadAt("2026-12-01T12:00:00Z");
        progressRepository.save(progress);

        // Page 0, size 2, sort=title
        mockMvc.perform(get("/api/series")
                        .param("sort", "title")
                        .param("page", "0")
                        .param("size", "2")
                        .cookie(adminAuthCookie))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Total-Count", "5"))
                .andExpect(header().string("X-Page", "0"))
                .andExpect(header().string("X-Page-Size", "2"))
                .andExpect(header().string("X-Has-More", "true"))
                .andExpect(jsonPath("$", hasSize(2)))
                .andExpect(jsonPath("$[0].id").value(sA.getId()))
                .andExpect(jsonPath("$[1].id").value(sB.getId()));

        // Page 2, size 2 -> last partial page (1 item), hasMore=false
        mockMvc.perform(get("/api/series")
                        .param("sort", "title")
                        .param("page", "2")
                        .param("size", "2")
                        .cookie(adminAuthCookie))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Total-Count", "5"))
                .andExpect(header().string("X-Page", "2"))
                .andExpect(header().string("X-Page-Size", "2"))
                .andExpect(header().string("X-Has-More", "false"))
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].id").value(sE.getId()));

        // Beyond last page -> empty body, hasMore=false
        mockMvc.perform(get("/api/series")
                        .param("sort", "title")
                        .param("page", "5")
                        .param("size", "2")
                        .cookie(adminAuthCookie))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Total-Count", "5"))
                .andExpect(header().string("X-Has-More", "false"))
                .andExpect(jsonPath("$", hasSize(0)));

        // sort=createdAt
        SmartFilterService.PagedSeriesResult createdAtPage = smartFilterService.evaluatePage(
                adminUserId,
                new SmartFilterCriteria(lib.getId(), null, List.of(), List.of(), List.of(), "ALL", false, "createdAt"),
                0,
                3
        );
        assertThat(createdAtPage.totalCount()).isEqualTo(5);
        assertThat(createdAtPage.hasMore()).isTrue();
        assertThat(createdAtPage.items()).extracting(ApiDtos.SeriesDto::id)
                .containsExactly(sE.getId(), sD.getId(), sC.getId());

        // sort=chapterCount
        SmartFilterService.PagedSeriesResult chapterCountPage = smartFilterService.evaluatePage(
                adminUserId,
                new SmartFilterCriteria(lib.getId(), null, List.of(), List.of(), List.of(), "ALL", false, "chapterCount"),
                0,
                3
        );
        assertThat(chapterCountPage.items()).extracting(ApiDtos.SeriesDto::id)
                .containsExactly(sC.getId(), sA.getId(), sB.getId());

        // sort=progress
        SmartFilterService.PagedSeriesResult progressPage = smartFilterService.evaluatePage(
                adminUserId,
                new SmartFilterCriteria(lib.getId(), null, List.of(), List.of(), List.of(), "ALL", false, "progress"),
                0,
                2
        );
        assertThat(progressPage.items().get(0).id()).isEqualTo(sA.getId());
    }

    @Test
    void sqlInjectionAndLikeWildcardsAreSafelyEscaped() throws Exception {
        LibraryEntity lib = createLibrary("인젝션 테스트");

        SeriesEntity percentSeries = createSeries(lib.getId(), "100% Pure", null, null, null, null, "ONGOING", "EVERYONE");
        SeriesEntity underscoreSeries = createSeries(lib.getId(), "foo_bar", null, null, null, null, "ONGOING", "EVERYONE");
        SeriesEntity plainSeries = createSeries(lib.getId(), "fooXbar", null, null, null, null, "ONGOING", "EVERYONE");
        SeriesEntity quoteSeries = createSeries(lib.getId(), "O'Brien's Tale", null, null, null, null, "ONGOING", "EVERYONE");

        // Literal '%' must only match "100% Pure", NOT all rows
        mockMvc.perform(get("/api/series").param("query", "%").cookie(adminAuthCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].id").value(percentSeries.getId()));

        // Literal '_' must only match "foo_bar", NOT "fooXbar"
        mockMvc.perform(get("/api/series").param("query", "foo_bar").cookie(adminAuthCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].id").value(underscoreSeries.getId()));

        // Literal single quote matches "O'Brien's Tale"
        mockMvc.perform(get("/api/series").param("query", "O'Brien").cookie(adminAuthCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].id").value(quoteSeries.getId()));

        // Classic SQL injection payloads must return 0 matches and leave table intact
        for (String payload : List.of("' OR '1'='1", "'; DROP TABLE series; --", "foo' UNION SELECT 1--")) {
            mockMvc.perform(get("/api/series").param("query", payload).cookie(adminAuthCookie))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$", hasSize(0)));
        }

        // Verify all 4 series still exist
        assertThat(seriesRepository.count()).isEqualTo(4L);
        assertThat(plainSeries.getId()).isNotNull();
    }

    @Test
    void canPushDownHandlesFallbackCases() {
        assertThat(queryBuilder.canPushDown(SmartFilterCriteria.empty())).isTrue();
        assertThat(queryBuilder.canPushDown(new SmartFilterCriteria(
                1L, "판타지 Action", List.of("ONGOING"), List.of("TEEN"),
                List.of("액션"), "READING", true, "chapterCount", "작가"
        ))).isTrue();

        // Unknown sort key falls back to in-memory path
        assertThat(queryBuilder.canPushDown(new SmartFilterCriteria(
                null, null, List.of(), List.of(), List.of(), "ALL", false, "customMemorySort"
        ))).isFalse();

        // Non-ASCII cased letter falls back for accurate Unicode case folding
        assertThat(queryBuilder.canPushDown(new SmartFilterCriteria(
                null, "Café", List.of(), List.of(), List.of(), "ALL", false, "title"
        ))).isFalse();
    }

    private LibraryEntity createLibrary(String name) {
        LibraryEntity lib = new LibraryEntity();
        lib.setName(name);
        lib.setType("MANGA");
        lib.setGroupingMode("AUTO_SERIES");
        lib.setDefaultStorageType("LOCAL");
        return libraryRepository.save(lib);
    }

    private SeriesEntity createSeries(
            long libraryId,
            String title,
            String localizedTitle,
            String author,
            String artist,
            String publisher,
            String status,
            String ageRating
    ) {
        SeriesEntity series = new SeriesEntity();
        series.setLibraryId(libraryId);
        series.setTitle(title);
        series.setSortTitle(title.toLowerCase());
        series.setLocalizedTitle(localizedTitle);
        series.setAuthor(author);
        series.setArtist(artist);
        series.setPublisher(publisher);
        series.setPublicationStatus(status);
        series.setAgeRating(ageRating);
        return seriesRepository.save(series);
    }

    private VolumeEntity createVolume(long seriesId, double volumeNumber, String name) {
        VolumeEntity vol = new VolumeEntity();
        vol.setSeriesId(seriesId);
        vol.setVolumeNumber(volumeNumber);
        vol.setName(name);
        return volumeRepository.save(vol);
    }

    private ChapterEntity createChapter(
            long libraryId,
            long seriesId,
            long volumeId,
            double chapterNumber,
            String title,
            boolean cached,
            String storageType
    ) {
        ChapterEntity ch = new ChapterEntity();
        ch.setLibraryId(libraryId);
        ch.setSeriesId(seriesId);
        ch.setVolumeId(volumeId);
        ch.setChapterNumber(chapterNumber);
        ch.setTitle(title);
        ch.setTotalPages(20);
        ch.setFileSize(1024L);
        ch.setFileFormat("CBZ");
        ch.setStorageType(storageType);
        ch.setOriginalFilename(title + ".cbz");
        ch.setOriginalChecksum(UUID.randomUUID().toString());
        ch.setCached(cached);
        return chapterRepository.save(ch);
    }

    private static Cookie extractCookieByName(MvcResult result, String name) {
        for (String header : result.getResponse().getHeaders(HttpHeaders.SET_COOKIE)) {
            if (header.startsWith(name + "=")) {
                String valuePart = header.substring((name + "=").length());
                int semicolon = valuePart.indexOf(';');
                String value = semicolon >= 0 ? valuePart.substring(0, semicolon) : valuePart;
                return new Cookie(name, value);
            }
        }
        return null;
    }
}
