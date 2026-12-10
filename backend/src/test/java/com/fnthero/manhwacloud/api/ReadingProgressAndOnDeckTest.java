package com.fnthero.manhwacloud.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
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
import com.fnthero.manhwacloud.domain.VolumeEntity;
import com.fnthero.manhwacloud.domain.VolumeRepository;
import com.fnthero.manhwacloud.metadata.SeriesTagService;
import com.fnthero.manhwacloud.security.JwtTokenService;
import jakarta.servlet.http.Cookie;
import java.nio.file.Path;
import java.time.Instant;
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
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ReadingProgressAndOnDeckTest {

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
    private SeriesRepository seriesRepository;

    @Autowired
    private VolumeRepository volumeRepository;

    @Autowired
    private ChapterRepository chapterRepository;

    @Autowired
    private ReadingProgressRepository progressRepository;

    @Autowired
    private SeriesTagService seriesTagService;

    private Cookie authCookie;
    private Cookie xsrfCookie;

    @BeforeEach
    void setUp() throws Exception {
        progressRepository.deleteAll();
        chapterRepository.deleteAll();
        volumeRepository.deleteAll();
        seriesRepository.deleteAll();
        libraryRepository.deleteAll();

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
    void rejectsStaleDeviceUpdatesAndLetsCurrentDeviceMoveBackward() throws Exception {
        LibraryEntity library = createLibrary("공유 읽기 위치");
        SeriesEntity series = createSeries(library.getId(), "기기 전환");
        VolumeEntity volume = createVolume(series.getId(), 1.0, "1권");
        ChapterEntity chapter = createChapter(library.getId(), series.getId(), volume.getId(), 1.0, "1화", 20);
        String root = "/api/chapters/" + chapter.getId();

        mockMvc.perform(get(root).cookie(authCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.progressRevision").value(0));
        saveProgressWithRevision(root, 14, 0).andExpect(status().isOk()).andExpect(jsonPath("$.revision").value(1));
        saveProgressWithRevision(root, 4, 0).andExpect(status().isConflict());
        mockMvc.perform(get("/api/series/{id}", series.getId()).cookie(authCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.chapters[0].progress.currentPage").value(14))
                .andExpect(jsonPath("$.chapters[0].progressRevision").value(1));

        saveProgressWithRevision(root, 8, 1).andExpect(status().isOk())
                .andExpect(jsonPath("$.currentPage").value(8))
                .andExpect(jsonPath("$.revision").value(2));

        mockMvc.perform(delete(root + "/read").cookie(authCookie, xsrfCookie)
                        .header("X-XSRF-TOKEN", xsrfCookie.getValue()))
                .andExpect(status().isOk());
        saveProgressWithRevision(root, 3, 2).andExpect(status().isConflict());
        saveProgressWithRevision(root, 3, 0).andExpect(status().isConflict());
        mockMvc.perform(get(root).cookie(authCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.progress").value(nullValue()))
                .andExpect(jsonPath("$.progressRevision").value(3));
        saveProgressWithRevision(root, 3, 3).andExpect(status().isOk()).andExpect(jsonPath("$.revision").value(4));
    }

    private ResultActions saveProgressWithRevision(String chapter, int page, long revision) throws Exception {
        return mockMvc.perform(put(chapter + "/progress").cookie(authCookie, xsrfCookie)
                .header("X-XSRF-TOKEN", xsrfCookie.getValue())
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"currentPage":%d,"totalPages":20,"expectedRevision":%d}
                        """.formatted(page, revision)));
    }

    @Test
    void updatesOnlySelectedMetadataAndKeepsLockedTitlesAndCovers() throws Exception {
        LibraryEntity library = createLibrary("일괄 편집");
        SeriesEntity first = createSeries(library.getId(), "첫 작품");
        SeriesEntity second = createSeries(library.getId(), "둘째 작품");
        SeriesEntity other = createSeries(library.getId(), "세 번째 작품");
        seriesTagService.syncSeriesTags(first.getId(), List.of("액션", "Common"));
        seriesTagService.syncSeriesTags(second.getId(), List.of("판타지", "Common"));
        seriesTagService.syncSeriesTags(other.getId(), List.of("Common"));

        mockMvc.perform(put("/api/series/bulk").cookie(authCookie, xsrfCookie)
                        .header("X-XSRF-TOKEN", xsrfCookie.getValue()).contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"seriesIds":[%d,%d],"author":"새 작가","publicationStatus":"COMPLETED",
                                 "addTags":["추천"],"removeTags":["common"]}
                                """.formatted(first.getId(), second.getId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.updatedCount").value(2));
        assertThat(seriesRepository.findById(first.getId()).orElseThrow().getAuthor()).isEqualTo("새 작가");
        assertThat(seriesRepository.findById(second.getId()).orElseThrow().getPublicationStatus()).isEqualTo("COMPLETED");
        assertThat(seriesTagService.getTagsBySeriesId(first.getId())).containsExactlyInAnyOrder("액션", "추천");
        assertThat(seriesTagService.getTagsBySeriesId(second.getId())).containsExactlyInAnyOrder("판타지", "추천");
        assertThat(seriesTagService.getTagsBySeriesId(other.getId())).containsExactly("Common");

        mockMvc.perform(put("/api/series/{id}", first.getId()).cookie(authCookie, xsrfCookie)
                        .header("X-XSRF-TOKEN", xsrfCookie.getValue()).contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"title":"직접 수정한 제목","titleLocked":true,"coverLocked":true}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.titleLocked").value(true))
                .andExpect(jsonPath("$.coverLocked").value(true));
        mockMvc.perform(put("/api/series/{id}", first.getId()).cookie(authCookie, xsrfCookie)
                        .header("X-XSRF-TOKEN", xsrfCookie.getValue()).contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"title":"잠금된 제목 덮어쓰기"}
                                """))
                .andExpect(status().isConflict());
        seriesRepository.updateCoverIfUnlocked(first.getId(), "new-cover.webp", Instant.now().toString());
        SeriesEntity locked = seriesRepository.findById(first.getId()).orElseThrow();
        assertThat(locked.getSourceTitle()).isEqualTo("첫 작품");
        assertThat(locked.getTitle()).isEqualTo("직접 수정한 제목");
        assertThat(locked.getCoverPath()).isNull();

        mockMvc.perform(put("/api/series/{id}", first.getId()).cookie(authCookie, xsrfCookie)
                        .header("X-XSRF-TOKEN", xsrfCookie.getValue()).contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"title":"잠금 해제 후 수정","titleLocked":false,"coverLocked":false}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.title").value("잠금 해제 후 수정"));
        seriesRepository.updateCoverIfUnlocked(first.getId(), "new-cover.webp", Instant.now().toString());
        assertThat(seriesRepository.findById(first.getId()).orElseThrow().getCoverPath()).isEqualTo("new-cover.webp");
    }

    @Test
    void batchReadPreviousSeriesReadVolumeUnreadAndKavitaOnDeckLifecycle() throws Exception {
        LibraryEntity library = createLibrary("만화 라이브러리");
        SeriesEntity series = createSeries(library.getId(), "나 혼자만 레벨업");
        seriesTagService.syncSeriesTags(series.getId(), List.of("액션", "판타지"));

        VolumeEntity vol1 = createVolume(series.getId(), 1.0, "1권");
        VolumeEntity vol2 = createVolume(series.getId(), 2.0, "2권");

        ChapterEntity ch1 = createChapter(library.getId(), series.getId(), vol1.getId(), 1.0, "1화", 20);
        ChapterEntity ch2 = createChapter(library.getId(), series.getId(), vol1.getId(), 2.0, "2화", 20);
        ChapterEntity ch3 = createChapter(library.getId(), series.getId(), vol2.getId(), 3.0, "3화", 20);
        ChapterEntity ch4 = createChapter(library.getId(), series.getId(), vol2.getId(), 4.0, "4화", 20);
        ChapterEntity ch5 = createChapter(library.getId(), series.getId(), vol2.getId(), 5.0, "5화", 20);

        // 1. POST /api/chapters/{ch3}/read-previous -> updatedCount == 3, ch1..3 completed, ch4..5 unread
        mockMvc.perform(post("/api/chapters/{chapterId}/read-previous", ch3.getId())
                        .cookie(authCookie, xsrfCookie)
                        .header("X-XSRF-TOKEN", xsrfCookie.getValue()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.updatedCount").value(3))
                .andExpect(jsonPath("$.seriesId").value(series.getId()));

        List<ReadingProgressEntity> afterPrevRead = progressRepository.findAll();
        assertThat(afterPrevRead).hasSize(3);
        assertThat(afterPrevRead)
                .extracting(rp -> rp.getId().getChapterId())
                .containsExactlyInAnyOrder(ch1.getId(), ch2.getId(), ch3.getId());
        assertThat(afterPrevRead).allSatisfy(rp -> {
            assertThat(rp.isCompleted()).isTrue();
            assertThat(rp.getCurrentPage()).isEqualTo(20);
            assertThat(rp.getTotalPages()).isEqualTo(20);
            assertThat(rp.getCompletedAt()).isNotBlank();
        });

        // 2. GET /api/dashboard -> onDeck has size 1 and onDeck[0].chapter.id == ch4 (plus series tags populated)
        mockMvc.perform(get("/api/dashboard").cookie(authCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.onDeck", hasSize(1)))
                .andExpect(jsonPath("$.onDeck[0].chapter.id").value(ch4.getId()))
                .andExpect(jsonPath("$.onDeck[0].progress").value(nullValue()))
                .andExpect(jsonPath("$.onDeck[0].series.tags", containsInAnyOrder("액션", "판타지")))
                .andExpect(jsonPath("$.recentlyAdded[0].tags", containsInAnyOrder("액션", "판타지")))
                .andExpect(jsonPath("$.recentlyUpdated[0].tags", containsInAnyOrder("액션", "판타지")));

        // 3. Partially read ch4 (page 5/20, isCompleted: false) -> onDeck[0].chapter.id == ch4 with currentPage == 5
        mockMvc.perform(put("/api/chapters/{id}/progress", ch4.getId())
                        .cookie(authCookie, xsrfCookie)
                        .header("X-XSRF-TOKEN", xsrfCookie.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"currentPage\":5,\"totalPages\":20,\"isCompleted\":false}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.currentPage").value(5))
                .andExpect(jsonPath("$.isCompleted").value(false));

        mockMvc.perform(get("/api/dashboard").cookie(authCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.onDeck", hasSize(1)))
                .andExpect(jsonPath("$.onDeck[0].chapter.id").value(ch4.getId()))
                .andExpect(jsonPath("$.onDeck[0].progress.currentPage").value(5))
                .andExpect(jsonPath("$.onDeck[0].progress.isCompleted").value(false));

        // 4. POST /api/series/{seriesId}/read -> onDeck is empty []
        mockMvc.perform(post("/api/series/{seriesId}/read", series.getId())
                        .cookie(authCookie, xsrfCookie)
                        .header("X-XSRF-TOKEN", xsrfCookie.getValue()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.updatedCount").value(2))
                .andExpect(jsonPath("$.seriesId").value(series.getId()));

        mockMvc.perform(get("/api/dashboard").cookie(authCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.onDeck", hasSize(0)));

        // 5. DELETE /api/volumes/{vol2Id}/read -> Vol 2 chapters (ch3, ch4, ch5) progress deleted (updatedCount == 3),
        //    onDeck[0].chapter.id == ch3 (since ch2 is latest completed and ch3 is next unread)
        mockMvc.perform(delete("/api/volumes/{volumeId}/read", vol2.getId())
                        .cookie(authCookie, xsrfCookie)
                        .header("X-XSRF-TOKEN", xsrfCookie.getValue()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.updatedCount").value(3))
                .andExpect(jsonPath("$.seriesId").value(series.getId()));

        mockMvc.perform(get("/api/dashboard").cookie(authCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.onDeck", hasSize(1)))
                .andExpect(jsonPath("$.onDeck[0].chapter.id").value(ch3.getId()))
                .andExpect(jsonPath("$.onDeck[0].progress").value(nullValue()));

        // Mark Vol 2 read and then mark entire series unread
        mockMvc.perform(post("/api/volumes/{volumeId}/read", vol2.getId())
                        .cookie(authCookie, xsrfCookie)
                        .header("X-XSRF-TOKEN", xsrfCookie.getValue()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.updatedCount").value(3))
                .andExpect(jsonPath("$.seriesId").value(series.getId()));

        mockMvc.perform(delete("/api/series/{seriesId}/read", series.getId())
                        .cookie(authCookie, xsrfCookie)
                        .header("X-XSRF-TOKEN", xsrfCookie.getValue()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.updatedCount").value(5))
                .andExpect(jsonPath("$.seriesId").value(series.getId()));

        assertThat(progressRepository.findAll()).isEmpty();
    }

    @Test
    void singleChapterReadUnreadWrapAroundAndErrorStatuses() throws Exception {
        LibraryEntity library = createLibrary("단행본 라이브러리");
        SeriesEntity series = createSeries(library.getId(), "전지적 독자 시점");
        VolumeEntity vol1 = createVolume(series.getId(), 1.0, "1권");
        VolumeEntity vol2 = createVolume(series.getId(), 2.0, "2권");

        // Chapter numbers reset per volume to verify (volumeNumber ASC, chapterNumber ASC, id ASC) ordering
        ChapterEntity v1Ch1 = createChapter(library.getId(), series.getId(), vol1.getId(), 1.0, "1권 1화", 18);
        ChapterEntity v1Ch2 = createChapter(library.getId(), series.getId(), vol1.getId(), 2.0, "1권 2화", 22);
        ChapterEntity v2Ch1 = createChapter(library.getId(), series.getId(), vol2.getId(), 1.0, "2권 1화", 24);

        // Single chapter read -> next chapter in volume order is v1Ch2 (NOT v2Ch1 despite chapterNumber=1.0)
        mockMvc.perform(post("/api/chapters/{chapterId}/read", v1Ch1.getId())
                        .cookie(authCookie, xsrfCookie)
                        .header("X-XSRF-TOKEN", xsrfCookie.getValue()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.updatedCount").value(1))
                .andExpect(jsonPath("$.seriesId").value(series.getId()));

        mockMvc.perform(get("/api/dashboard").cookie(authCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.onDeck", hasSize(1)))
                .andExpect(jsonPath("$.onDeck[0].chapter.id").value(v1Ch2.getId()));

        // Single chapter unread -> progress deleted, On Deck becomes empty
        mockMvc.perform(delete("/api/chapters/{chapterId}/read", v1Ch1.getId())
                        .cookie(authCookie, xsrfCookie)
                        .header("X-XSRF-TOKEN", xsrfCookie.getValue()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.updatedCount").value(1))
                .andExpect(jsonPath("$.seriesId").value(series.getId()));

        mockMvc.perform(get("/api/dashboard").cookie(authCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.onDeck", hasSize(0)));

        // Mark only last chapter (v2Ch1) read -> On Deck wraps around to v1Ch1
        mockMvc.perform(post("/api/chapters/{chapterId}/read", v2Ch1.getId())
                        .cookie(authCookie, xsrfCookie)
                        .header("X-XSRF-TOKEN", xsrfCookie.getValue()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.updatedCount").value(1));

        mockMvc.perform(get("/api/dashboard").cookie(authCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.onDeck", hasSize(1)))
                .andExpect(jsonPath("$.onDeck[0].chapter.id").value(v1Ch1.getId()));

        // 404 on missing IDs
        mockMvc.perform(post("/api/chapters/999999/read")
                        .cookie(authCookie, xsrfCookie)
                        .header("X-XSRF-TOKEN", xsrfCookie.getValue()))
                .andExpect(status().isNotFound());
        mockMvc.perform(delete("/api/chapters/999999/read")
                        .cookie(authCookie, xsrfCookie)
                        .header("X-XSRF-TOKEN", xsrfCookie.getValue()))
                .andExpect(status().isNotFound());
        mockMvc.perform(post("/api/chapters/999999/read-previous")
                        .cookie(authCookie, xsrfCookie)
                        .header("X-XSRF-TOKEN", xsrfCookie.getValue()))
                .andExpect(status().isNotFound());
        mockMvc.perform(post("/api/volumes/999999/read")
                        .cookie(authCookie, xsrfCookie)
                        .header("X-XSRF-TOKEN", xsrfCookie.getValue()))
                .andExpect(status().isNotFound());
        mockMvc.perform(delete("/api/volumes/999999/read")
                        .cookie(authCookie, xsrfCookie)
                        .header("X-XSRF-TOKEN", xsrfCookie.getValue()))
                .andExpect(status().isNotFound());
        mockMvc.perform(post("/api/series/999999/read")
                        .cookie(authCookie, xsrfCookie)
                        .header("X-XSRF-TOKEN", xsrfCookie.getValue()))
                .andExpect(status().isNotFound());
        mockMvc.perform(delete("/api/series/999999/read")
                        .cookie(authCookie, xsrfCookie)
                        .header("X-XSRF-TOKEN", xsrfCookie.getValue()))
                .andExpect(status().isNotFound());

        // 401 when unauthenticated (with valid CSRF token)
        mockMvc.perform(post("/api/chapters/{chapterId}/read", v1Ch1.getId())
                        .cookie(xsrfCookie)
                        .header("X-XSRF-TOKEN", xsrfCookie.getValue()))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/series/{seriesId}/read", series.getId())
                        .cookie(xsrfCookie)
                        .header("X-XSRF-TOKEN", xsrfCookie.getValue()))
                .andExpect(status().isUnauthorized());

        // 403 Forbidden when CSRF header is missing on state-changing request
        mockMvc.perform(post("/api/chapters/{chapterId}/read", v1Ch1.getId())
                        .cookie(authCookie, xsrfCookie))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/chapters/{chapterId}/read", v1Ch1.getId())
                        .cookie(authCookie))
                .andExpect(status().isForbidden());
    }

    @Test
    void monotonicIsoStringRemainsStrictlyLexicographicalAcrossMillisecondAndSecondBoundaries() {
        Instant msBoundaryBase = Instant.parse("2026-12-07T00:00:00.123999Z");
        String m0 = ReadingProgressBatchService.monotonicIsoString(msBoundaryBase, 0);
        String m1 = ReadingProgressBatchService.monotonicIsoString(msBoundaryBase, 1); // .124000Z (exact ms)
        String m2 = ReadingProgressBatchService.monotonicIsoString(msBoundaryBase, 2); // .124001Z
        String m3 = ReadingProgressBatchService.monotonicIsoString(msBoundaryBase, 3); // .124002Z

        assertThat(m0).isEqualTo("2026-12-07T00:00:00.123999Z");
        assertThat(m1).isEqualTo("2026-12-07T00:00:00.124000Z");
        assertThat(m2).isEqualTo("2026-12-07T00:00:00.124001Z");
        assertThat(m3).isEqualTo("2026-12-07T00:00:00.124002Z");
        assertThat(m0).isLessThan(m1);
        assertThat(m1).isLessThan(m2);
        assertThat(m2).isLessThan(m3);

        Instant secBoundaryBase = Instant.parse("2026-12-07T00:00:00.999999Z");
        String s0 = ReadingProgressBatchService.monotonicIsoString(secBoundaryBase, 0);
        String s1 = ReadingProgressBatchService.monotonicIsoString(secBoundaryBase, 1); // .000000Z (exact second)
        String s2 = ReadingProgressBatchService.monotonicIsoString(secBoundaryBase, 2); // .000001Z

        assertThat(s0).isEqualTo("2026-12-07T00:00:00.999999Z");
        assertThat(s1).isEqualTo("2026-12-07T00:00:01.000000Z");
        assertThat(s2).isEqualTo("2026-12-07T00:00:01.000001Z");
        assertThat(s0).isLessThan(s1);
        assertThat(s1).isLessThan(s2);
    }

    @Test
    void preservesCompletedAtHandlesEmptySeriesAndKeepsScanningPastCompletedSeriesUpToTwelve() throws Exception {
        LibraryEntity library = createLibrary("엣지케이스 라이브러리");

        // Empty series (0 chapters) read/unread -> updatedCount == 0 cleanly
        SeriesEntity emptySeries = createSeries(library.getId(), "빈 시리즈");
        mockMvc.perform(post("/api/series/{seriesId}/read", emptySeries.getId())
                        .cookie(authCookie, xsrfCookie)
                        .header("X-XSRF-TOKEN", xsrfCookie.getValue()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.updatedCount").value(0))
                .andExpect(jsonPath("$.seriesId").value(emptySeries.getId()));

        mockMvc.perform(delete("/api/series/{seriesId}/read", emptySeries.getId())
                        .cookie(authCookie, xsrfCookie)
                        .header("X-XSRF-TOKEN", xsrfCookie.getValue()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.updatedCount").value(0))
                .andExpect(jsonPath("$.seriesId").value(emptySeries.getId()));

        // Preserves completedAt when already completed, while updating anchor lastReadAt
        SeriesEntity rereadSeries = createSeries(library.getId(), "재읽음 테스트");
        VolumeEntity rVol = createVolume(rereadSeries.getId(), 1.0, "1권");
        ChapterEntity rCh1 = createChapter(library.getId(), rereadSeries.getId(), rVol.getId(), 1.0, "1화", 0);
        ChapterEntity rCh2 = createChapter(library.getId(), rereadSeries.getId(), rVol.getId(), 2.0, "2화", 15);
        ChapterEntity rCh3 = createChapter(library.getId(), rereadSeries.getId(), rVol.getId(), 3.0, "3화", 15);

        mockMvc.perform(post("/api/chapters/{chapterId}/read", rCh1.getId())
                        .cookie(authCookie, xsrfCookie)
                        .header("X-XSRF-TOKEN", xsrfCookie.getValue()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.updatedCount").value(1));

        ReadingProgressEntity ch1Before = progressRepository.findByIdChapterId(rCh1.getId()).get(0);
        assertThat(ch1Before.getCurrentPage()).isEqualTo(1); // Math.max(1, 0)
        String originalCompletedAt = ch1Before.getCompletedAt();
        String originalLastReadAt = ch1Before.getLastReadAt();

        Thread.sleep(5);
        // Re-marking rCh1 read keeps completedAt, updatedCount == 0, updates lastReadAt on anchor
        mockMvc.perform(post("/api/chapters/{chapterId}/read", rCh1.getId())
                        .cookie(authCookie, xsrfCookie)
                        .header("X-XSRF-TOKEN", xsrfCookie.getValue()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.updatedCount").value(0));

        ReadingProgressEntity ch1After = progressRepository.findByIdChapterId(rCh1.getId()).get(0);
        assertThat(ch1After.getCompletedAt()).isEqualTo(originalCompletedAt);
        assertThat(ch1After.getLastReadAt()).isGreaterThan(originalLastReadAt);

        // Create 13 additional series: 12 partially read + 2 fully completed (including rereadSeries once completed)
        for (int i = 1; i <= 12; i++) {
            SeriesEntity s = createSeries(library.getId(), "진행중 시리즈 " + i);
            VolumeEntity v = createVolume(s.getId(), 1.0, "1권");
            ChapterEntity c1 = createChapter(library.getId(), s.getId(), v.getId(), 1.0, "1화", 10);
            createChapter(library.getId(), s.getId(), v.getId(), 2.0, "2화", 10);
            mockMvc.perform(post("/api/chapters/{chapterId}/read", c1.getId())
                            .cookie(authCookie, xsrfCookie)
                            .header("X-XSRF-TOKEN", xsrfCookie.getValue()))
                    .andExpect(status().isOk());
        }
        // Complete rereadSeries AFTER the 12 active series so it sits at the very top of recentProgress
        mockMvc.perform(post("/api/series/{seriesId}/read", rereadSeries.getId())
                        .cookie(authCookie, xsrfCookie)
                        .header("X-XSRF-TOKEN", xsrfCookie.getValue()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.updatedCount").value(2)); // rCh2 + rCh3

        // Completed series at top must NOT consume any of the 12 On Deck slots
        mockMvc.perform(get("/api/dashboard").cookie(authCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.onDeck", hasSize(12)));
    }

    private LibraryEntity createLibrary(String name) {
        LibraryEntity lib = new LibraryEntity();
        lib.setName(name);
        lib.setType("MANGA");
        lib.setGroupingMode("AUTO_SERIES");
        lib.setDefaultStorageType("LOCAL");
        return libraryRepository.save(lib);
    }

    private SeriesEntity createSeries(long libraryId, String title) {
        SeriesEntity series = new SeriesEntity();
        series.setLibraryId(libraryId);
        series.setTitle(title);
        series.setSortTitle(title.toLowerCase());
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
            int totalPages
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
