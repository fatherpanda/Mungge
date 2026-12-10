package com.fnthero.manhwacloud.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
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
import com.fnthero.manhwacloud.domain.SmartFilterEntity;
import com.fnthero.manhwacloud.domain.SmartFilterRepository;
import com.fnthero.manhwacloud.domain.TagRepository;
import com.fnthero.manhwacloud.domain.UserRepository;
import com.fnthero.manhwacloud.domain.VolumeEntity;
import com.fnthero.manhwacloud.domain.VolumeRepository;
import com.fnthero.manhwacloud.metadata.SeriesTagService;
import com.fnthero.manhwacloud.security.JwtTokenService;
import jakarta.servlet.http.Cookie;
import java.nio.file.Path;
import java.util.List;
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
class SmartFilterAndShelfTest {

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
    private ObjectMapper objectMapper;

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
    private SmartFilterRepository smartFilterRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private SeriesTagService seriesTagService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private Cookie authCookie;
    private Cookie xsrfCookie;

    @BeforeEach
    void setUp() throws Exception {
        smartFilterRepository.deleteAll();
        seriesTagRepository.deleteAll();
        tagRepository.deleteAll();
        progressRepository.deleteAll();
        chapterRepository.deleteAll();
        volumeRepository.deleteAll();
        seriesRepository.deleteAll();
        libraryRepository.deleteAll();
        userRepository.findByUsername("user2").ifPresent(userRepository::delete);

        mockMvc.perform(post("/api/auth/setup")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"readeradmin\",\"password\":\"supersecret123\"}"));

        MvcResult loginResult = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"readeradmin\",\"password\":\"supersecret123\"}"))
                .andExpect(status().isOk())
                .andReturn();

        authCookie = extractCookieByName(loginResult, JwtTokenService.AUTH_COOKIE_NAME);
        assertThat(authCookie).isNotNull();

        MvcResult meResult = mockMvc.perform(get("/api/auth/me").cookie(authCookie))
                .andExpect(status().isOk())
                .andReturn();

        xsrfCookie = extractCookieByName(meResult, "XSRF-TOKEN");
        assertThat(xsrfCookie).isNotNull();
    }

    @Test
    void smartFilterEvaluationDashboardShelvesCorruptedJsonAndUserIsolation() throws Exception {
        LibraryEntity library = createLibrary("메인 라이브러리");

        // S1: ONGOING, EVERYONE, tags ["판타지"], 2 chapters, untouched -> UNREAD
        SeriesEntity s1 = createSeries(library.getId(), "가나다 판타지", "ONGOING", "EVERYONE");
        seriesTagService.syncSeriesTags(s1.getId(), List.of("판타지"));
        VolumeEntity v1 = createVolume(s1.getId(), 1.0, "1권");
        createChapter(library.getId(), s1.getId(), v1.getId(), 1.0, "S1 1화", false);
        createChapter(library.getId(), s1.getId(), v1.getId(), 2.0, "S1 2화", false);

        // S2: COMPLETED, TEEN, tags ["판타지", "액션"], 2 chapters, 1st chapter completed -> READING
        SeriesEntity s2 = createSeries(library.getId(), "나비 액션", "COMPLETED", "TEEN");
        seriesTagService.syncSeriesTags(s2.getId(), List.of("판타지", "액션"));
        VolumeEntity v2 = createVolume(s2.getId(), 1.0, "1권");
        ChapterEntity s2c1 = createChapter(library.getId(), s2.getId(), v2.getId(), 1.0, "S2 1화", true);
        createChapter(library.getId(), s2.getId(), v2.getId(), 2.0, "S2 2화", false);

        mockMvc.perform(post("/api/chapters/{chapterId}/read", s2c1.getId())
                        .cookie(authCookie, xsrfCookie)
                        .header("X-XSRF-TOKEN", xsrfCookie.getValue()))
                .andExpect(status().isOk());

        // S3: COMPLETED, MATURE, tags ["로맨스"], 1 chapter, completed -> COMPLETED
        SeriesEntity s3 = createSeries(library.getId(), "다람쥐 로맨스", "COMPLETED", "MATURE");
        seriesTagService.syncSeriesTags(s3.getId(), List.of("로맨스"));
        VolumeEntity v3 = createVolume(s3.getId(), 1.0, "1권");
        ChapterEntity s3c1 = createChapter(library.getId(), s3.getId(), v3.getId(), 1.0, "S3 1화", false);

        mockMvc.perform(post("/api/chapters/{chapterId}/read", s3c1.getId())
                        .cookie(authCookie, xsrfCookie)
                        .header("X-XSRF-TOKEN", xsrfCookie.getValue()))
                .andExpect(status().isOk());

        // 1. readStatus filters
        mockMvc.perform(get("/api/series").param("readStatus", "UNREAD").cookie(authCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].id").value(s1.getId()));

        mockMvc.perform(get("/api/series").param("readStatus", "READING").cookie(authCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].id").value(s2.getId()));

        mockMvc.perform(get("/api/series").param("readStatus", "COMPLETED").cookie(authCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].id").value(s3.getId()));

        // 2. AND tags filter, multi-value status/ageRating OR filters, query tag match, cacheOnly
        mockMvc.perform(get("/api/series").param("tags", "판타지,액션").cookie(authCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].id").value(s2.getId()));

        mockMvc.perform(get("/api/series")
                        .param("statuses", "COMPLETED")
                        .param("ageRatings", "TEEN,MATURE")
                        .cookie(authCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(2)))
                .andExpect(jsonPath("$[0].id").value(s2.getId()))
                .andExpect(jsonPath("$[1].id").value(s3.getId()));

        mockMvc.perform(get("/api/series").param("query", "액션").cookie(authCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].id").value(s2.getId()));

        mockMvc.perform(get("/api/series").param("cacheOnly", "true").cookie(authCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].id").value(s2.getId()));

        // 3. POST /api/smart-filters -> 201 Created, duplicate name -> 409 Conflict
        String createReadingFantasyJson = """
                {
                  "name": "읽는 중 판타지",
                  "criteria": {
                    "tags": ["판타지"],
                    "readStatus": "READING"
                  },
                  "pinned": true
                }
                """;
        MvcResult createResult = mockMvc.perform(post("/api/smart-filters")
                        .cookie(authCookie, xsrfCookie)
                        .header("X-XSRF-TOKEN", xsrfCookie.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createReadingFantasyJson))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.name").value("읽는 중 판타지"))
                .andExpect(jsonPath("$.pinned").value(true))
                .andExpect(jsonPath("$.sortOrder").value(0))
                .andExpect(jsonPath("$.criteria.readStatus").value("READING"))
                .andExpect(jsonPath("$.criteria.tags[0]").value("판타지"))
                .andReturn();
        long filter1Id = objectMapper.readTree(createResult.getResponse().getContentAsString()).get("id").asLong();

        mockMvc.perform(post("/api/smart-filters")
                        .cookie(authCookie, xsrfCookie)
                        .header("X-XSRF-TOKEN", xsrfCookie.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createReadingFantasyJson))
                .andExpect(status().isConflict());

        // Second pinned filter matching 0 series should be omitted from Dashboard customShelves
        String createEmptyFilterJson = """
                {
                  "name": "빈 필터 선반",
                  "criteria": {
                    "tags": ["없는태그"]
                  },
                  "pinned": true
                }
                """;
        MvcResult createEmptyResult = mockMvc.perform(post("/api/smart-filters")
                        .cookie(authCookie, xsrfCookie)
                        .header("X-XSRF-TOKEN", xsrfCookie.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createEmptyFilterJson))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.sortOrder").value(1))
                .andReturn();
        long filter2Id = objectMapper.readTree(createEmptyResult.getResponse().getContentAsString()).get("id").asLong();

        // 4. GET /api/series?smartFilterId={id} -> [S2]
        mockMvc.perform(get("/api/series")
                        .param("smartFilterId", String.valueOf(filter1Id))
                        .cookie(authCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].id").value(s2.getId()));

        // 5. GET /api/dashboard -> customShelves has "읽는 중 판타지" with totalCount == 1 and items[0].id == S2.id
        mockMvc.perform(get("/api/dashboard").cookie(authCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.customShelves", hasSize(1)))
                .andExpect(jsonPath("$.customShelves[0].smartFilterId").value(filter1Id))
                .andExpect(jsonPath("$.customShelves[0].name").value("읽는 중 판타지"))
                .andExpect(jsonPath("$.customShelves[0].totalCount").value(1))
                .andExpect(jsonPath("$.customShelves[0].items", hasSize(1)))
                .andExpect(jsonPath("$.customShelves[0].items[0].id").value(s2.getId()));

        // 6. Insert SmartFilterEntity directly with corrupted filterJson = "{broken-json" and pinned = true
        long adminUserId = userRepository.findByUsername("readeradmin").orElseThrow().getId();
        SmartFilterEntity corrupted = new SmartFilterEntity();
        corrupted.setUserId(adminUserId);
        corrupted.setName("손상된 필터");
        corrupted.setFilterJson("{broken-json");
        corrupted.setPinned(true);
        corrupted.setSortOrder(2);
        SmartFilterEntity savedCorrupted = smartFilterRepository.saveAndFlush(corrupted);

        // Verify GET /api/smart-filters and GET /api/dashboard return 200 OK without throwing 500
        mockMvc.perform(get("/api/smart-filters").cookie(authCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(3)))
                .andExpect(jsonPath("$[2].name").value("손상된 필터"))
                .andExpect(jsonPath("$[2].criteria.readStatus").value("ALL"))
                .andExpect(jsonPath("$[2].criteria.sort").value("recent"));

        mockMvc.perform(get("/api/dashboard").cookie(authCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.customShelves", hasSize(2)))
                .andExpect(jsonPath("$.customShelves[0].name").value("읽는 중 판타지"))
                .andExpect(jsonPath("$.customShelves[1].name").value("손상된 필터"))
                .andExpect(jsonPath("$.customShelves[1].totalCount").value(3));

        // 7. Reorder filters -> normalizes sortOrder 0..2
        String reorderBody = String.format("{\"filterIds\":[%d,%d,%d]}",
                savedCorrupted.getId(), filter2Id, filter1Id);
        mockMvc.perform(put("/api/smart-filters/reorder")
                        .cookie(authCookie, xsrfCookie)
                        .header("X-XSRF-TOKEN", xsrfCookie.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(reorderBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(3)))
                .andExpect(jsonPath("$[0].id").value(savedCorrupted.getId()))
                .andExpect(jsonPath("$[0].sortOrder").value(0))
                .andExpect(jsonPath("$[1].id").value(filter2Id))
                .andExpect(jsonPath("$[1].sortOrder").value(1))
                .andExpect(jsonPath("$[2].id").value(filter1Id))
                .andExpect(jsonPath("$[2].sortOrder").value(2));

        // 8. Unpin filter1 -> removed from dashboard customShelves
        mockMvc.perform(put("/api/smart-filters/{id}", filter1Id)
                        .cookie(authCookie, xsrfCookie)
                        .header("X-XSRF-TOKEN", xsrfCookie.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"pinned\":false}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pinned").value(false));

        mockMvc.perform(get("/api/dashboard").cookie(authCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.customShelves", hasSize(1)))
                .andExpect(jsonPath("$.customShelves[0].smartFilterId").value(savedCorrupted.getId()));

        // 9. Second user isolation -> 403 Forbidden on filter1Id
        mockMvc.perform(post("/api/admin/users")
                        .cookie(authCookie, xsrfCookie)
                        .header("X-XSRF-TOKEN", xsrfCookie.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"user2\",\"password\":\"user2pass123\",\"role\":\"USER\"}"))
                .andExpect(status().isCreated());

        MvcResult user2Login = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"user2\",\"password\":\"user2pass123\"}"))
                .andExpect(status().isOk())
                .andReturn();
        Cookie user2Auth = extractCookieByName(user2Login, JwtTokenService.AUTH_COOKIE_NAME);
        assertThat(user2Auth).isNotNull();

        MvcResult user2Me = mockMvc.perform(get("/api/auth/me").cookie(user2Auth))
                .andExpect(status().isOk())
                .andReturn();
        Cookie user2Xsrf = extractCookieByName(user2Me, "XSRF-TOKEN");
        assertThat(user2Xsrf).isNotNull();

        mockMvc.perform(get("/api/series")
                        .param("smartFilterId", String.valueOf(filter1Id))
                        .cookie(user2Auth))
                .andExpect(status().isForbidden());

        mockMvc.perform(put("/api/smart-filters/{id}", filter1Id)
                        .cookie(user2Auth, user2Xsrf)
                        .header("X-XSRF-TOKEN", user2Xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"탈취 시도\"}"))
                .andExpect(status().isForbidden());

        mockMvc.perform(delete("/api/smart-filters/{id}", filter1Id)
                        .cookie(user2Auth, user2Xsrf)
                        .header("X-XSRF-TOKEN", user2Xsrf.getValue()))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/smart-filters").cookie(user2Auth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(0)));

        // 10. Delete filter1 as owner -> 204 No Content, then 404 on missing
        mockMvc.perform(delete("/api/smart-filters/{id}", filter1Id)
                        .cookie(authCookie, xsrfCookie)
                        .header("X-XSRF-TOKEN", xsrfCookie.getValue()))
                .andExpect(status().isNoContent());

        mockMvc.perform(get("/api/series")
                        .param("smartFilterId", String.valueOf(filter1Id))
                        .cookie(authCookie))
                .andExpect(status().isNotFound());
    }

    @Test
    void sortingLibraryScopePartialPageThresholdShelfCapAndValidationErrors() throws Exception {
        LibraryEntity lib1 = createLibrary("라이브러리 1");
        LibraryEntity lib2 = createLibrary("라이브러리 2");

        // Create 13 series in lib1 (plus 1 in lib2) to verify limitPerShelf=12 and libraryId scoping
        SeriesEntity first = null;
        SeriesEntity last = null;
        ChapterEntity firstChapter = null;
        ChapterEntity lastChapter = null;
        for (int i = 1; i <= 13; i++) {
            String title = String.format("시리즈 %02d", i);
            SeriesEntity s = createSeries(lib1.getId(), title, "ONGOING", "EVERYONE");
            VolumeEntity v = createVolume(s.getId(), 1.0, "1권");
            ChapterEntity c = createChapter(lib1.getId(), s.getId(), v.getId(), 1.0, title + " 1화", false);
            if (i == 1) {
                first = s;
                firstChapter = c;
            }
            if (i == 13) {
                last = s;
                lastChapter = c;
            }
        }
        SeriesEntity otherLibSeries = createSeries(lib2.getId(), "다른 라이브러리 작품", "ONGOING", "EVERYONE");
        VolumeEntity otherVol = createVolume(otherLibSeries.getId(), 1.0, "1권");
        createChapter(lib2.getId(), otherLibSeries.getId(), otherVol.getId(), 1.0, "타1화", false);

        // currentPage == 1 (not completed) stays UNREAD; currentPage == 2 becomes READING
        mockMvc.perform(put("/api/chapters/{id}/progress", firstChapter.getId())
                        .cookie(authCookie, xsrfCookie)
                        .header("X-XSRF-TOKEN", xsrfCookie.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"currentPage\":1,\"totalPages\":20,\"isCompleted\":false}"))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/series")
                        .param("libraryId", String.valueOf(lib1.getId()))
                        .param("readStatus", "READING")
                        .cookie(authCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(0)));

        mockMvc.perform(put("/api/chapters/{id}/progress", firstChapter.getId())
                        .cookie(authCookie, xsrfCookie)
                        .header("X-XSRF-TOKEN", xsrfCookie.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"currentPage\":2,\"totalPages\":20,\"isCompleted\":false}"))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/series")
                        .param("libraryId", String.valueOf(lib1.getId()))
                        .param("readStatus", "READING")
                        .cookie(authCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].id").value(first.getId()));

        // Progress on lastChapter after firstChapter -> sort=progress puts last first, then first
        mockMvc.perform(put("/api/chapters/{id}/progress", lastChapter.getId())
                        .cookie(authCookie, xsrfCookie)
                        .header("X-XSRF-TOKEN", xsrfCookie.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"currentPage\":3,\"totalPages\":20,\"isCompleted\":false}"))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/series")
                        .param("libraryId", String.valueOf(lib1.getId()))
                        .param("sort", "progress")
                        .cookie(authCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(13)))
                .andExpect(jsonPath("$[0].id").value(last.getId()))
                .andExpect(jsonPath("$[1].id").value(first.getId()));

        // Pinned smart filter for lib1 -> Dashboard customShelf has totalCount==13 and items capped at 12
        MvcResult lib1FilterRes = mockMvc.perform(post("/api/smart-filters")
                        .cookie(authCookie, xsrfCookie)
                        .header("X-XSRF-TOKEN", xsrfCookie.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(String.format("""
                                {
                                  "name": "라이브러리 1 전체",
                                  "criteria": {
                                    "libraryId": %d,
                                    "sort": "title"
                                  },
                                  "pinned": true
                                }
                                """, lib1.getId())))
                .andExpect(status().isCreated())
                .andReturn();
        long lib1FilterId = objectMapper.readTree(lib1FilterRes.getResponse().getContentAsString()).get("id").asLong();

        mockMvc.perform(post("/api/smart-filters")
                        .cookie(authCookie, xsrfCookie)
                        .header("X-XSRF-TOKEN", xsrfCookie.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"보조 필터\",\"pinned\":false}"))
                .andExpect(status().isCreated());

        mockMvc.perform(get("/api/dashboard").cookie(authCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.customShelves", hasSize(1)))
                .andExpect(jsonPath("$.customShelves[0].smartFilterId").value(lib1FilterId))
                .andExpect(jsonPath("$.customShelves[0].totalCount").value(13))
                .andExpect(jsonPath("$.customShelves[0].items", hasSize(12)))
                .andExpect(jsonPath("$.customShelves[0].items[0].id").value(first.getId()));

        // Rename conflict -> 409, blank name -> 400, missing -> 404, unauthenticated -> 401
        mockMvc.perform(put("/api/smart-filters/{id}", lib1FilterId)
                        .cookie(authCookie, xsrfCookie)
                        .header("X-XSRF-TOKEN", xsrfCookie.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"보조 필터\"}"))
                .andExpect(status().isConflict());

        mockMvc.perform(post("/api/smart-filters")
                        .cookie(authCookie, xsrfCookie)
                        .header("X-XSRF-TOKEN", xsrfCookie.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"   \"}"))
                .andExpect(status().isBadRequest());

        mockMvc.perform(put("/api/smart-filters/{id}", lib1FilterId)
                        .cookie(authCookie, xsrfCookie)
                        .header("X-XSRF-TOKEN", xsrfCookie.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"   \"}"))
                .andExpect(status().isBadRequest());

        mockMvc.perform(delete("/api/smart-filters/999999")
                        .cookie(authCookie, xsrfCookie)
                        .header("X-XSRF-TOKEN", xsrfCookie.getValue()))
                .andExpect(status().isNotFound());

        mockMvc.perform(get("/api/smart-filters"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void variableLengthIsoTimestampsSortChronologicallyForRecentAndProgress() throws Exception {
        LibraryEntity library = createLibrary("타임스탬프 정렬 테스트");
        SeriesEntity olderWholeSecond = createSeries(library.getId(), "가 작품", "ONGOING", "EVERYONE");
        SeriesEntity newerFractional = createSeries(library.getId(), "나 작품", "ONGOING", "EVERYONE");
        VolumeEntity v1 = createVolume(olderWholeSecond.getId(), 1.0, "1권");
        VolumeEntity v2 = createVolume(newerFractional.getId(), 1.0, "1권");
        ChapterEntity c1 = createChapter(library.getId(), olderWholeSecond.getId(), v1.getId(), 1.0, "1화", false);
        ChapterEntity c2 = createChapter(library.getId(), newerFractional.getId(), v2.getId(), 1.0, "1화", false);

        // 'Z' (ASCII 90) > '.' (ASCII 46): naive string comparison puts ...09Z ahead of ...09.123456Z
        jdbcTemplate.update("UPDATE series SET updated_at = ? WHERE id = ?",
                "2026-12-07T01:00:09Z", olderWholeSecond.getId());
        jdbcTemplate.update("UPDATE series SET updated_at = ? WHERE id = ?",
                "2026-12-07T01:00:09.123456Z", newerFractional.getId());

        long adminUserId = userRepository.findByUsername("readeradmin").orElseThrow().getId();
        ReadingProgressEntity p1 = new ReadingProgressEntity();
        p1.setId(new ReadingProgressId(adminUserId, c1.getId()));
        p1.setCurrentPage(5);
        p1.setTotalPages(20);
        p1.setLastReadAt("2026-12-07T01:00:09Z");
        progressRepository.save(p1);

        ReadingProgressEntity p2 = new ReadingProgressEntity();
        p2.setId(new ReadingProgressId(adminUserId, c2.getId()));
        p2.setCurrentPage(5);
        p2.setTotalPages(20);
        p2.setLastReadAt("2026-12-07T01:00:09.123456Z");
        progressRepository.save(p2);

        mockMvc.perform(get("/api/series")
                        .param("libraryId", String.valueOf(library.getId()))
                        .param("sort", "recent")
                        .cookie(authCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(2)))
                .andExpect(jsonPath("$[0].id").value(newerFractional.getId()))
                .andExpect(jsonPath("$[1].id").value(olderWholeSecond.getId()));

        mockMvc.perform(get("/api/series")
                        .param("libraryId", String.valueOf(library.getId()))
                        .param("sort", "progress")
                        .cookie(authCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(2)))
                .andExpect(jsonPath("$[0].id").value(newerFractional.getId()))
                .andExpect(jsonPath("$[1].id").value(olderWholeSecond.getId()));
    }

    private LibraryEntity createLibrary(String name) {
        LibraryEntity lib = new LibraryEntity();
        lib.setName(name);
        lib.setType("MANGA");
        lib.setGroupingMode("AUTO_SERIES");
        lib.setDefaultStorageType("LOCAL");
        return libraryRepository.save(lib);
    }

    private SeriesEntity createSeries(long libraryId, String title, String status, String ageRating) {
        SeriesEntity series = new SeriesEntity();
        series.setLibraryId(libraryId);
        series.setTitle(title);
        series.setSortTitle(title.toLowerCase());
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
            boolean cached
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
        ch.setStorageType("LOCAL");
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
