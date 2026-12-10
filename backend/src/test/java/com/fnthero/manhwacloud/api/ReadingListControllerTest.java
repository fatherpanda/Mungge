package com.fnthero.manhwacloud.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.nullValue;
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
import com.fnthero.manhwacloud.domain.ReadingListEntity;
import com.fnthero.manhwacloud.domain.ReadingListItemRepository;
import com.fnthero.manhwacloud.domain.ReadingListRepository;
import com.fnthero.manhwacloud.domain.ReadingProgressRepository;
import com.fnthero.manhwacloud.domain.SeriesEntity;
import com.fnthero.manhwacloud.domain.SeriesRepository;
import com.fnthero.manhwacloud.domain.UserRepository;
import com.fnthero.manhwacloud.domain.VolumeEntity;
import com.fnthero.manhwacloud.domain.VolumeRepository;
import com.fnthero.manhwacloud.security.JwtTokenService;
import jakarta.servlet.http.Cookie;
import java.nio.file.Path;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ReadingListControllerTest {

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
    private ReadingListRepository readingListRepository;

    @Autowired
    private ReadingListItemRepository readingListItemRepository;

    @Autowired
    private UserRepository userRepository;

    private Cookie authCookie;
    private Cookie xsrfCookie;

    @BeforeEach
    void setUp() throws Exception {
        readingListItemRepository.deleteAll();
        readingListRepository.deleteAll();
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
    void crossoverReadingListLifecycleDeduplicationReorderResumeAndUserIsolation() throws Exception {
        LibraryEntity library = createLibrary("만화 라이브러리");

        SeriesEntity seriesA = createSeries(library.getId(), "시리즈 A", "lib-1/series-a.webp");
        VolumeEntity volA1 = createVolume(seriesA.getId(), 1.0, "A 1권");
        ChapterEntity chA1 = createChapter(library.getId(), seriesA.getId(), volA1.getId(), 1.0, "A 1화", 20, "lib-1/ch-a1.webp");
        ChapterEntity chA2 = createChapter(library.getId(), seriesA.getId(), volA1.getId(), 2.0, "A 2화", 20, null);

        SeriesEntity seriesB = createSeries(library.getId(), "시리즈 B", "lib-1/series-b.webp");
        VolumeEntity volB1 = createVolume(seriesB.getId(), 1.0, "B 1권");
        ChapterEntity chB1 = createChapter(library.getId(), seriesB.getId(), volB1.getId(), 1.0, "B 1화", 18, null);
        ChapterEntity chB2 = createChapter(library.getId(), seriesB.getId(), volB1.getId(), 2.0, "B 2화", 22, null);

        // 1. POST /api/reading-lists "크로스오버 정주행" -> 201 Created, duplicate name -> 409 Conflict
        MvcResult createResult = mockMvc.perform(post("/api/reading-lists")
                        .cookie(authCookie, xsrfCookie)
                        .header("X-XSRF-TOKEN", xsrfCookie.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"크로스오버 정주행\",\"description\":\"세계관 공유 정주행 순서\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.name").value("크로스오버 정주행"))
                .andExpect(jsonPath("$.description").value("세계관 공유 정주행 순서"))
                .andExpect(jsonPath("$.itemCount").value(0))
                .andExpect(jsonPath("$.completedCount").value(0))
                .andExpect(jsonPath("$.coverPath").value(nullValue()))
                .andReturn();

        JsonNode createdJson = objectMapper.readTree(createResult.getResponse().getContentAsString());
        long listId = createdJson.get("id").asLong();

        mockMvc.perform(post("/api/reading-lists")
                        .cookie(authCookie, xsrfCookie)
                        .header("X-XSRF-TOKEN", xsrfCookie.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"크로스오버 정주행\",\"description\":\"중복\"}"))
                .andExpect(status().isConflict());

        // 2. POST /api/reading-lists/{id}/items with chapterIds: [A1, B1, A1, A2] -> deduplicates intra-request A1 -> 3 items [A1, B1, A2], sortOrder 0,1,2, resumeChapterId == A1
        String addChaptersBody = String.format("{\"chapterIds\":[%d,%d,%d,%d]}",
                chA1.getId(), chB1.getId(), chA1.getId(), chA2.getId());
        mockMvc.perform(post("/api/reading-lists/{id}/items", listId)
                        .cookie(authCookie, xsrfCookie)
                        .header("X-XSRF-TOKEN", xsrfCookie.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(addChaptersBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(listId))
                .andExpect(jsonPath("$.itemCount").value(3))
                .andExpect(jsonPath("$.completedCount").value(0))
                .andExpect(jsonPath("$.resumeChapterId").value(chA1.getId()))
                .andExpect(jsonPath("$.items", hasSize(3)))
                .andExpect(jsonPath("$.items[0].sortOrder").value(0))
                .andExpect(jsonPath("$.items[0].chapter.id").value(chA1.getId()))
                .andExpect(jsonPath("$.items[0].seriesId").value(seriesA.getId()))
                .andExpect(jsonPath("$.items[0].seriesTitle").value("시리즈 A"))
                .andExpect(jsonPath("$.items[0].volumeName").value("A 1권"))
                .andExpect(jsonPath("$.items[1].sortOrder").value(1))
                .andExpect(jsonPath("$.items[1].chapter.id").value(chB1.getId()))
                .andExpect(jsonPath("$.items[1].seriesId").value(seriesB.getId()))
                .andExpect(jsonPath("$.items[1].seriesTitle").value("시리즈 B"))
                .andExpect(jsonPath("$.items[1].volumeName").value("B 1권"))
                .andExpect(jsonPath("$.items[2].sortOrder").value(2))
                .andExpect(jsonPath("$.items[2].chapter.id").value(chA2.getId()));

        // 3. Re-adding [B1] skips duplicate and keeps 3 items
        mockMvc.perform(post("/api/reading-lists/{id}/items", listId)
                        .cookie(authCookie, xsrfCookie)
                        .header("X-XSRF-TOKEN", xsrfCookie.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(String.format("{\"chapterIds\":[%d]}", chB1.getId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.itemCount").value(3))
                .andExpect(jsonPath("$.items", hasSize(3)));

        // Adding by volumeId: volB1 appends only B2 (since B1 already exists!) -> 4 items [A1, B1, A2, B2]
        mockMvc.perform(post("/api/reading-lists/{id}/items", listId)
                        .cookie(authCookie, xsrfCookie)
                        .header("X-XSRF-TOKEN", xsrfCookie.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(String.format("{\"volumeId\":%d}", volB1.getId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.itemCount").value(4))
                .andExpect(jsonPath("$.items", hasSize(4)))
                .andExpect(jsonPath("$.items[0].chapter.id").value(chA1.getId()))
                .andExpect(jsonPath("$.items[1].chapter.id").value(chB1.getId()))
                .andExpect(jsonPath("$.items[2].chapter.id").value(chA2.getId()))
                .andExpect(jsonPath("$.items[3].chapter.id").value(chB2.getId()))
                .andExpect(jsonPath("$.items[3].sortOrder").value(3));

        // 4. Mark A1 as read -> GET /api/reading-lists/{id} reports completedCount == 1, itemCount == 4, resumeChapterId == B1
        mockMvc.perform(post("/api/chapters/{chapterId}/read", chA1.getId())
                        .cookie(authCookie, xsrfCookie)
                        .header("X-XSRF-TOKEN", xsrfCookie.getValue()))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/reading-lists/{id}", listId).cookie(authCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.itemCount").value(4))
                .andExpect(jsonPath("$.completedCount").value(1))
                .andExpect(jsonPath("$.resumeChapterId").value(chB1.getId()))
                .andExpect(jsonPath("$.items[0].progress.isCompleted").value(true))
                .andExpect(jsonPath("$.items[1].progress").value(nullValue()));

        // Summary list reflects itemCount, completedCount, and first chapter's coverPath
        mockMvc.perform(get("/api/reading-lists").cookie(authCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].id").value(listId))
                .andExpect(jsonPath("$[0].itemCount").value(4))
                .andExpect(jsonPath("$[0].completedCount").value(1))
                .andExpect(jsonPath("$[0].coverPath").value("lib-1/ch-a1.webp"));

        // 5. PUT /api/reading-lists/{id}/items/reorder with [A1, A2, B1, B2] -> sortOrder 0..3 updated and resumeChapterId == A2
        String reorderBody = String.format("{\"chapterIds\":[%d,%d,%d,%d]}",
                chA1.getId(), chA2.getId(), chB1.getId(), chB2.getId());
        mockMvc.perform(put("/api/reading-lists/{id}/items/reorder", listId)
                        .cookie(authCookie, xsrfCookie)
                        .header("X-XSRF-TOKEN", xsrfCookie.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(reorderBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.resumeChapterId").value(chA2.getId()))
                .andExpect(jsonPath("$.items[0].sortOrder").value(0))
                .andExpect(jsonPath("$.items[0].chapter.id").value(chA1.getId()))
                .andExpect(jsonPath("$.items[1].sortOrder").value(1))
                .andExpect(jsonPath("$.items[1].chapter.id").value(chA2.getId()))
                .andExpect(jsonPath("$.items[2].sortOrder").value(2))
                .andExpect(jsonPath("$.items[2].chapter.id").value(chB1.getId()))
                .andExpect(jsonPath("$.items[3].sortOrder").value(3))
                .andExpect(jsonPath("$.items[3].chapter.id").value(chB2.getId()));

        // 6. DELETE /api/reading-lists/{id}/items/{A2} -> 3 items left with normalized sortOrder 0, 1, 2
        mockMvc.perform(delete("/api/reading-lists/{id}/items/{chapterId}", listId, chA2.getId())
                        .cookie(authCookie, xsrfCookie)
                        .header("X-XSRF-TOKEN", xsrfCookie.getValue()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.itemCount").value(3))
                .andExpect(jsonPath("$.resumeChapterId").value(chB1.getId()))
                .andExpect(jsonPath("$.items", hasSize(3)))
                .andExpect(jsonPath("$.items[0].sortOrder").value(0))
                .andExpect(jsonPath("$.items[0].chapter.id").value(chA1.getId()))
                .andExpect(jsonPath("$.items[1].sortOrder").value(1))
                .andExpect(jsonPath("$.items[1].chapter.id").value(chB1.getId()))
                .andExpect(jsonPath("$.items[2].sortOrder").value(2))
                .andExpect(jsonPath("$.items[2].chapter.id").value(chB2.getId()));

        // 7. Create second user user2 and verify GET/PUT/DELETE (and item mutations) on user1's reading list return 403 Forbidden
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

        mockMvc.perform(get("/api/reading-lists/{id}", listId).cookie(user2Auth))
                .andExpect(status().isForbidden());

        mockMvc.perform(put("/api/reading-lists/{id}", listId)
                        .cookie(user2Auth, user2Xsrf)
                        .header("X-XSRF-TOKEN", user2Xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"해킹 시도\",\"description\":\"nope\"}"))
                .andExpect(status().isForbidden());

        mockMvc.perform(delete("/api/reading-lists/{id}", listId)
                        .cookie(user2Auth, user2Xsrf)
                        .header("X-XSRF-TOKEN", user2Xsrf.getValue()))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/reading-lists/{id}/items", listId)
                        .cookie(user2Auth, user2Xsrf)
                        .header("X-XSRF-TOKEN", user2Xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(String.format("{\"chapterIds\":[%d]}", chA2.getId())))
                .andExpect(status().isForbidden());

        mockMvc.perform(put("/api/reading-lists/{id}/items/reorder", listId)
                        .cookie(user2Auth, user2Xsrf)
                        .header("X-XSRF-TOKEN", user2Xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(String.format("{\"chapterIds\":[%d]}", chA1.getId())))
                .andExpect(status().isForbidden());

        mockMvc.perform(delete("/api/reading-lists/{id}/items/{chapterId}", listId, chB1.getId())
                        .cookie(user2Auth, user2Xsrf)
                        .header("X-XSRF-TOKEN", user2Xsrf.getValue()))
                .andExpect(status().isForbidden());

        // user2 sees empty reading lists and can create their own list with the same name
        mockMvc.perform(get("/api/reading-lists").cookie(user2Auth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(0)));

        mockMvc.perform(post("/api/reading-lists")
                        .cookie(user2Auth, user2Xsrf)
                        .header("X-XSRF-TOKEN", user2Xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"크로스오버 정주행\",\"description\":\"user2 전용\"}"))
                .andExpect(status().isCreated());
    }

    @Test
    void seriesAddCoverFallbackAllCompletedWrapPartialReorderRenameDeleteAndErrorStatuses() throws Exception {
        LibraryEntity library = createLibrary("단행본 라이브러리");
        SeriesEntity series = createSeries(library.getId(), "전지적 독자 시점", "lib-1/series-fallback.webp");
        VolumeEntity vol1 = createVolume(series.getId(), 1.0, "1권");
        VolumeEntity vol2 = createVolume(series.getId(), 2.0, "2권");

        // Chapter coverPath is null -> summary coverPath falls back to series.coverPath
        ChapterEntity v1Ch1 = createChapter(library.getId(), series.getId(), vol1.getId(), 1.0, "1권 1화", 15, null);
        ChapterEntity v1Ch2 = createChapter(library.getId(), series.getId(), vol1.getId(), 2.0, "1권 2화", 15, null);
        ChapterEntity v2Ch1 = createChapter(library.getId(), series.getId(), vol2.getId(), 1.0, "2권 1화", 15, null);

        // Create two reading lists to verify updatedAt DESC ordering and rename 409 check
        MvcResult firstRes = mockMvc.perform(post("/api/reading-lists")
                        .cookie(authCookie, xsrfCookie)
                        .header("X-XSRF-TOKEN", xsrfCookie.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"리스트 1\",\"description\":\"첫번째\"}"))
                .andExpect(status().isCreated())
                .andReturn();
        JsonNode list1CreatedNode = objectMapper.readTree(firstRes.getResponse().getContentAsString());
        long list1Id = list1CreatedNode.get("id").asLong();
        String list1UpdatedAfterCreate = list1CreatedNode.get("updatedAt").asText();

        MvcResult secondRes = mockMvc.perform(post("/api/reading-lists")
                        .cookie(authCookie, xsrfCookie)
                        .header("X-XSRF-TOKEN", xsrfCookie.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"리스트 2\",\"description\":\"두번째\"}"))
                .andExpect(status().isCreated())
                .andReturn();
        long list2Id = objectMapper.readTree(secondRes.getResponse().getContentAsString()).get("id").asLong();

        // Empty list detail has resumeChapterId == null
        mockMvc.perform(get("/api/reading-lists/{id}", list1Id).cookie(authCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.resumeChapterId").value(nullValue()))
                .andExpect(jsonPath("$.items", hasSize(0)));

        // Add entire series to list1 -> ordered by (volumeNumber ASC, chapterNumber ASC, id ASC) & bumps list1 updatedAt to top
        MvcResult addSeriesRes = mockMvc.perform(post("/api/reading-lists/{id}/items", list1Id)
                        .cookie(authCookie, xsrfCookie)
                        .header("X-XSRF-TOKEN", xsrfCookie.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(String.format("{\"seriesId\":%d}", series.getId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.itemCount").value(3))
                .andExpect(jsonPath("$.items[0].chapter.id").value(v1Ch1.getId()))
                .andExpect(jsonPath("$.items[1].chapter.id").value(v1Ch2.getId()))
                .andExpect(jsonPath("$.items[2].chapter.id").value(v2Ch1.getId()))
                .andReturn();
        String list1UpdatedAfterAdd = objectMapper.readTree(addSeriesRes.getResponse().getContentAsString())
                .get("updatedAt").asText();
        assertThat(list1UpdatedAfterAdd).matches("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}\\.\\d{6}Z");
        assertThat(list1UpdatedAfterAdd).isGreaterThan(list1UpdatedAfterCreate);

        // GET /api/reading-lists -> ordered by updatedAt DESC (list1 is now first) and coverPath falls back to series coverPath
        mockMvc.perform(get("/api/reading-lists").cookie(authCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(2)))
                .andExpect(jsonPath("$[0].id").value(list1Id))
                .andExpect(jsonPath("$[0].coverPath").value("lib-1/series-fallback.webp"))
                .andExpect(jsonPath("$[1].id").value(list2Id));

        // Partial reorder + unknown ID: pass [v2Ch1, 999999] -> v2Ch1 first, omitted [v1Ch1, v1Ch2] appended in previous order
        mockMvc.perform(put("/api/reading-lists/{id}/items/reorder", list1Id)
                        .cookie(authCookie, xsrfCookie)
                        .header("X-XSRF-TOKEN", xsrfCookie.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(String.format("{\"chapterIds\":[%d,999999]}", v2Ch1.getId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].chapter.id").value(v2Ch1.getId()))
                .andExpect(jsonPath("$.items[0].sortOrder").value(0))
                .andExpect(jsonPath("$.items[1].chapter.id").value(v1Ch1.getId()))
                .andExpect(jsonPath("$.items[1].sortOrder").value(1))
                .andExpect(jsonPath("$.items[2].chapter.id").value(v1Ch2.getId()))
                .andExpect(jsonPath("$.items[2].sortOrder").value(2));

        // Mark entire series read -> all items completed -> resumeChapterId returns items[0].chapter.id (v2Ch1)
        mockMvc.perform(post("/api/series/{seriesId}/read", series.getId())
                        .cookie(authCookie, xsrfCookie)
                        .header("X-XSRF-TOKEN", xsrfCookie.getValue()))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/reading-lists/{id}", list1Id).cookie(authCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.completedCount").value(3))
                .andExpect(jsonPath("$.resumeChapterId").value(v2Ch1.getId()));

        // Rename list1 to list2's name -> 409; update list1 keeping own name -> 200; rename list1 to new name -> 200
        mockMvc.perform(put("/api/reading-lists/{id}", list1Id)
                        .cookie(authCookie, xsrfCookie)
                        .header("X-XSRF-TOKEN", xsrfCookie.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"리스트 2\",\"description\":\"충돌\"}"))
                .andExpect(status().isConflict());

        mockMvc.perform(put("/api/reading-lists/{id}", list1Id)
                        .cookie(authCookie, xsrfCookie)
                        .header("X-XSRF-TOKEN", xsrfCookie.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"리스트 1\",\"description\":\"설명 수정\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.description").value("설명 수정"))
                .andExpect(jsonPath("$.itemCount").value(3))
                .andExpect(jsonPath("$.completedCount").value(3));

        mockMvc.perform(put("/api/reading-lists/{id}", list1Id)
                        .cookie(authCookie, xsrfCookie)
                        .header("X-XSRF-TOKEN", xsrfCookie.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"전독시 정주행\",\"description\":\"설명 수정\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("전독시 정주행"));

        // Validation & 404 / 401 checks
        mockMvc.perform(post("/api/reading-lists")
                        .cookie(authCookie, xsrfCookie)
                        .header("X-XSRF-TOKEN", xsrfCookie.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"   \"}"))
                .andExpect(status().isBadRequest());

        mockMvc.perform(get("/api/reading-lists/999999").cookie(authCookie))
                .andExpect(status().isNotFound());

        mockMvc.perform(post("/api/reading-lists/{id}/items", list1Id)
                        .cookie(authCookie, xsrfCookie)
                        .header("X-XSRF-TOKEN", xsrfCookie.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"seriesId\":999999}"))
                .andExpect(status().isNotFound());

        mockMvc.perform(post("/api/reading-lists/{id}/items", list1Id)
                        .cookie(authCookie, xsrfCookie)
                        .header("X-XSRF-TOKEN", xsrfCookie.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"volumeId\":999999}"))
                .andExpect(status().isNotFound());

        mockMvc.perform(post("/api/reading-lists/{id}/items", list1Id)
                        .cookie(authCookie, xsrfCookie)
                        .header("X-XSRF-TOKEN", xsrfCookie.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"chapterIds\":[999999]}"))
                .andExpect(status().isNotFound());

        mockMvc.perform(delete("/api/reading-lists/{id}/items/{chapterId}", list2Id, v1Ch1.getId())
                        .cookie(authCookie, xsrfCookie)
                        .header("X-XSRF-TOKEN", xsrfCookie.getValue()))
                .andExpect(status().isNotFound());

        mockMvc.perform(get("/api/reading-lists"))
                .andExpect(status().isUnauthorized());

        // Missing CSRF header on state-changing request -> 403 Forbidden
        mockMvc.perform(post("/api/reading-lists")
                        .cookie(authCookie, xsrfCookie)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"CSRF 누락\"}"))
                .andExpect(status().isForbidden());

        // Delete list1 -> 204 No Content, then GET -> 404
        mockMvc.perform(delete("/api/reading-lists/{id}", list1Id)
                        .cookie(authCookie, xsrfCookie)
                        .header("X-XSRF-TOKEN", xsrfCookie.getValue()))
                .andExpect(status().isNoContent());

        mockMvc.perform(get("/api/reading-lists/{id}", list1Id).cookie(authCookie))
                .andExpect(status().isNotFound());
    }

    @Test
    void preUpdatePreservesFutureMonotonicTimestampAndConsecutiveUpdatesAdvanceWithoutSleeping() throws Exception {
        long userId = userRepository.findByUsername("readeradmin").orElseThrow().getId();

        ReadingListEntity entity = new ReadingListEntity();
        entity.setUserId(userId);
        entity.setName("단조 증가 검증 리스트");
        ReadingListEntity persisted = readingListRepository.saveAndFlush(entity);
        assertThat(persisted.getUpdatedAt()).matches("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}\\.\\d{6}Z");

        String futureTimestamp = ReadingListEntity.formatTimestamp(Instant.now().plusSeconds(60));
        persisted.setUpdatedAt(futureTimestamp);
        persisted.setDescription("미래 타임스탬프 보존 검증");
        ReadingListEntity updated = readingListRepository.saveAndFlush(persisted);
        assertThat(updated.getUpdatedAt()).isEqualTo(futureTimestamp);

        // Back-to-back updates via API even when updatedAt is ahead of wall clock must strictly advance
        MvcResult firstPut = mockMvc.perform(put("/api/reading-lists/{id}", persisted.getId())
                        .cookie(authCookie, xsrfCookie)
                        .header("X-XSRF-TOKEN", xsrfCookie.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"단조 증가 검증 리스트\",\"description\":\"연속 갱신 1\"}"))
                .andExpect(status().isOk())
                .andReturn();
        String afterFirstPut = objectMapper.readTree(firstPut.getResponse().getContentAsString())
                .get("updatedAt").asText();

        MvcResult secondPut = mockMvc.perform(put("/api/reading-lists/{id}", persisted.getId())
                        .cookie(authCookie, xsrfCookie)
                        .header("X-XSRF-TOKEN", xsrfCookie.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"단조 증가 검증 리스트\",\"description\":\"연속 갱신 2\"}"))
                .andExpect(status().isOk())
                .andReturn();
        String afterSecondPut = objectMapper.readTree(secondPut.getResponse().getContentAsString())
                .get("updatedAt").asText();

        assertThat(afterFirstPut).matches("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}\\.\\d{6}Z");
        assertThat(afterSecondPut).matches("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}\\.\\d{6}Z");
        assertThat(afterFirstPut).isGreaterThan(futureTimestamp);
        assertThat(afterSecondPut).isGreaterThan(afterFirstPut);
    }

    private LibraryEntity createLibrary(String name) {
        LibraryEntity lib = new LibraryEntity();
        lib.setName(name);
        lib.setType("MANGA");
        lib.setGroupingMode("AUTO_SERIES");
        lib.setDefaultStorageType("LOCAL");
        return libraryRepository.save(lib);
    }

    private SeriesEntity createSeries(long libraryId, String title, String coverPath) {
        SeriesEntity series = new SeriesEntity();
        series.setLibraryId(libraryId);
        series.setTitle(title);
        series.setSortTitle(title.toLowerCase());
        series.setCoverPath(coverPath);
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
            int totalPages,
            String coverPath
    ) {
        ChapterEntity ch = new ChapterEntity();
        ch.setLibraryId(libraryId);
        ch.setSeriesId(seriesId);
        ch.setVolumeId(volumeId);
        ch.setChapterNumber(chapterNumber);
        ch.setTitle(title);
        ch.setTotalPages(totalPages);
        ch.setFileSize(1024L);
        ch.setFileFormat("CBZ");
        ch.setStorageType("LOCAL");
        ch.setOriginalFilename(title + ".cbz");
        ch.setOriginalChecksum(UUID.randomUUID().toString());
        ch.setCoverPath(coverPath);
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
