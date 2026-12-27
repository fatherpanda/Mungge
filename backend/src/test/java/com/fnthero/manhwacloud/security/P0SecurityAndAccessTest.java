package com.fnthero.manhwacloud.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.not;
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
import com.fnthero.manhwacloud.domain.ChapterPageEntity;
import com.fnthero.manhwacloud.domain.ChapterPageRepository;
import com.fnthero.manhwacloud.domain.ChapterRepository;
import com.fnthero.manhwacloud.domain.LibraryEntity;
import com.fnthero.manhwacloud.domain.LibraryFolderRepository;
import com.fnthero.manhwacloud.domain.LibraryRepository;
import com.fnthero.manhwacloud.domain.PageBookmarkRepository;
import com.fnthero.manhwacloud.domain.SeriesEntity;
import com.fnthero.manhwacloud.domain.SeriesRepository;
import com.fnthero.manhwacloud.domain.UserEntity;
import com.fnthero.manhwacloud.domain.UserRepository;
import com.fnthero.manhwacloud.domain.VolumeEntity;
import com.fnthero.manhwacloud.domain.VolumeRepository;
import com.fnthero.manhwacloud.domain.WantToReadRepository;
import jakarta.servlet.http.Cookie;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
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
class P0SecurityAndAccessTest {

    @TempDir
    static Path tempDataDir;

    @TempDir
    static Path outsideDir;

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
    private LibraryFolderRepository libraryFolderRepository;

    @Autowired
    private SeriesRepository seriesRepository;

    @Autowired
    private VolumeRepository volumeRepository;

    @Autowired
    private ChapterRepository chapterRepository;

    @Autowired
    private ChapterPageRepository chapterPageRepository;

    @Autowired
    private PageBookmarkRepository bookmarkRepository;

    @Autowired
    private WantToReadRepository wantToReadRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private UserAuthCache userAuthCache;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private Cookie adminCookie;
    private Cookie adminXsrf;

    @BeforeEach
    void setUp() throws Exception {
        bookmarkRepository.deleteAll();
        wantToReadRepository.deleteAll();
        chapterPageRepository.deleteAll();
        chapterRepository.deleteAll();
        volumeRepository.deleteAll();
        seriesRepository.deleteAll();
        libraryFolderRepository.deleteAll();
        libraryRepository.deleteAll();
        jdbcTemplate.update("DELETE FROM user_library_access");
        for (UserEntity user : userRepository.findAll()) {
            if (!"p0admin".equals(user.getUsername())) {
                userRepository.delete(user);
            }
        }
        userAuthCache.invalidateAll();

        mockMvc.perform(post("/api/auth/setup")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"p0admin\",\"password\":\"supersecret123\"}"));

        SessionCookies adminSession = login("p0admin", "supersecret123");
        adminCookie = adminSession.authCookie();
        adminXsrf = adminSession.xsrfCookie();
    }

    @Test
    void nonAdminCannotPinOrUpdateChapterCover() throws Exception {
        createUser("regularuser", "pass1234", "USER", "ADULT");
        SessionCookies userSession = login("regularuser", "pass1234");

        LibraryEntity lib = createLibrary("핀 권한 테스트");
        SeriesEntity series = createSeries(lib.getId(), "권한 시리즈", "EVERYONE");
        VolumeEntity volume = createVolume(series.getId(), 1.0);
        Path dummyArchive = tempDataDir.resolve("local-storage").resolve("pin-test.cbz");
        Files.createDirectories(dummyArchive.getParent());
        Files.writeString(dummyArchive, "dummy");
        ChapterEntity chapter = createChapter(lib.getId(), series.getId(), volume.getId(), 1.0, "1화");
        chapter.setLocalPath(dummyArchive.toAbsolutePath().normalize().toString());
        chapterRepository.save(chapter);
        createPage(chapter.getId(), 1, "001.jpg");

        // Standard USER -> 403 Forbidden for pin and cover update (POST & PUT)
        mockMvc.perform(put("/api/chapters/" + chapter.getId() + "/pin")
                        .cookie(userSession.authCookie(), userSession.xsrfCookie())
                        .header("X-XSRF-TOKEN", userSession.xsrfCookie().getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"pinned\":true}"))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/chapters/" + chapter.getId() + "/cover")
                        .cookie(userSession.authCookie(), userSession.xsrfCookie())
                        .header("X-XSRF-TOKEN", userSession.xsrfCookie().getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"pageNumber\":1}"))
                .andExpect(status().isForbidden());

        mockMvc.perform(put("/api/chapters/" + chapter.getId() + "/cover")
                        .cookie(userSession.authCookie(), userSession.xsrfCookie())
                        .header("X-XSRF-TOKEN", userSession.xsrfCookie().getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"pageNumber\":1}"))
                .andExpect(status().isForbidden());

        // ADMIN -> allowed to pin
        mockMvc.perform(put("/api/chapters/" + chapter.getId() + "/pin")
                        .cookie(adminCookie, adminXsrf)
                        .header("X-XSRF-TOKEN", adminXsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"pinned\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.isPinned").value(true));
    }

    @Test
    void libraryWatchPathBlocksTraversalAndSymlinkEscape() throws Exception {
        // 1. Absolute path outside dataDir -> 400
        mockMvc.perform(post("/api/libraries")
                        .cookie(adminCookie, adminXsrf)
                        .header("X-XSRF-TOKEN", adminXsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(libraryPayload("외부경로", "/etc", null)))
                .andExpect(status().isBadRequest());

        // 2. Relative traversal escaping dataDir -> 400
        String traversal = tempDataDir.toAbsolutePath().normalize() + "/../../etc";
        mockMvc.perform(post("/api/libraries")
                        .cookie(adminCookie, adminXsrf)
                        .header("X-XSRF-TOKEN", adminXsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(libraryPayload("상대탈출", traversal, null)))
                .andExpect(status().isBadRequest());

        // 3. Symlink inside dataDir pointing outside -> 400 (both direct and non-existent child)
        Path symlink = tempDataDir.resolve("watch").resolve("escape-link-" + UUID.randomUUID());
        Files.createDirectories(symlink.getParent());
        Files.createSymbolicLink(symlink, outsideDir.toAbsolutePath().normalize());

        mockMvc.perform(post("/api/libraries")
                        .cookie(adminCookie, adminXsrf)
                        .header("X-XSRF-TOKEN", adminXsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(libraryPayload("심볼릭탈출", symlink.toString(), null)))
                .andExpect(status().isBadRequest());

        mockMvc.perform(post("/api/libraries")
                        .cookie(adminCookie, adminXsrf)
                        .header("X-XSRF-TOKEN", adminXsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(libraryPayload("심볼릭하위탈출", symlink.resolve("new-child").toString(), null)))
                .andExpect(status().isBadRequest());

        // 4. Valid non-existent directory under dataDir -> 201 Created
        Path validWatch = tempDataDir.resolve("watch").resolve("valid-new-dir");
        MvcResult created = mockMvc.perform(post("/api/libraries")
                        .cookie(adminCookie, adminXsrf)
                        .header("X-XSRF-TOKEN", adminXsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(libraryPayload("정상라이브러리", validWatch.toString(), null)))
                .andExpect(status().isCreated())
                .andReturn();

        long libId = objectMapper.readTree(created.getResponse().getContentAsString()).get("id").asLong();

        // 5. Update library with escaping watchPaths -> 400
        mockMvc.perform(put("/api/libraries/" + libId)
                        .cookie(adminCookie, adminXsrf)
                        .header("X-XSRF-TOKEN", adminXsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(libraryPayload("정상라이브러리", null, List.of("/etc"))))
                .andExpect(status().isBadRequest());

        // 6. Source cleanup preview with escaping watchPaths -> 400
        mockMvc.perform(post("/api/libraries/source-cleanup-preview")
                        .cookie(adminCookie, adminXsrf)
                        .header("X-XSRF-TOKEN", adminXsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "libraryId", libId,
                                "watchPaths", List.of(outsideDir.toAbsolutePath().toString())
                        ))))
                .andExpect(status().isBadRequest());
    }

    @Test
    void emptySelectionStaysClosedAfterDeletionAndLegacyAccessRequiresReview() throws Exception {
        LibraryEntity selected = createLibrary("Selected");
        LibraryEntity other = createLibrary("Other");
        createSeries(other.getId(), "Hidden", "EVERYONE");
        long id = createUser("scoped", "pass1234", "USER", "ADULT");
        Cookie cookie = login("scoped", "pass1234").authCookie();
        String url = "/api/admin/users/" + id + "/library-access";
        mockMvc.perform(get("/api/libraries").cookie(cookie)).andExpect(jsonPath("$", hasSize(0)));
        mockMvc.perform(get("/api/series").cookie(cookie)).andExpect(jsonPath("$", hasSize(0)));
        mockMvc.perform(put(url).cookie(adminCookie, adminXsrf).header("X-XSRF-TOKEN", adminXsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("mode", "SELECTED", "libraryIds", List.of(selected.getId())))))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/libraries").cookie(cookie)).andExpect(jsonPath("$[0].id").value(selected.getId()));
        libraryRepository.deleteById(selected.getId());
        mockMvc.perform(get("/api/libraries").cookie(cookie)).andExpect(jsonPath("$", hasSize(0)));
        jdbcTemplate.update("UPDATE users SET library_access_mode = 'PENDING' WHERE id = ?", id);
        mockMvc.perform(get(url).cookie(adminCookie)).andExpect(jsonPath("$.mode").value("PENDING"));
        mockMvc.perform(get("/api/libraries").cookie(cookie)).andExpect(jsonPath("$", hasSize(1)));
        mockMvc.perform(put(url).cookie(adminCookie, adminXsrf).header("X-XSRF-TOKEN", adminXsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"mode\":\"ALL\"}"))
                .andExpect(jsonPath("$.mode").value("ALL"));
        createLibrary("Future");
        mockMvc.perform(get("/api/libraries").cookie(cookie)).andExpect(jsonPath("$", hasSize(2)));
    }

    @Test
    void ageRatingAndLibraryAccessEnforcedAcrossApis() throws Exception {
        LibraryEntity libA = createLibrary("허용 라이브러리 A");
        libA.setWatchPath("/private/books");
        libraryRepository.save(libA);
        mockMvc.perform(get("/api/libraries").cookie(adminCookie))
                .andExpect(jsonPath("$[0].watchPath").value("/private/books"))
                .andExpect(jsonPath("$[0].watchPaths[0]").value("/private/books"));
        LibraryEntity libB = createLibrary("제한 라이브러리 B");

        SeriesEntity sEveryone = createSeries(libA.getId(), "전체이용가 작품", "EVERYONE");
        SeriesEntity sTeen = createSeries(libA.getId(), "청소년 작품", "TEEN");
        SeriesEntity sAdult = createSeries(libA.getId(), "성인 작품", "ADULT");
        SeriesEntity sOtherLib = createSeries(libB.getId(), "타 라이브러리 작품", "EVERYONE");

        VolumeEntity volAdult = createVolume(sAdult.getId(), 1.0);
        ChapterEntity chAdult = createChapter(libA.getId(), sAdult.getId(), volAdult.getId(), 1.0, "성인 1화");
        String adultCoverRel = "lib-" + libA.getId() + "/adult-cover.jpg";
        Path adultCoverFile = tempDataDir.resolve("thumbnails").resolve(adultCoverRel);
        Files.createDirectories(adultCoverFile.getParent());
        Files.write(adultCoverFile, new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xD9});
        chAdult.setCoverPath(adultCoverRel);
        chapterRepository.save(chAdult);
        createPage(chAdult.getId(), 1, "001.jpg");

        long teenUserId = createUser("teenuser", "pass1234", "USER", "TEEN");
        jdbcTemplate.update(
                "INSERT INTO user_library_access (user_id, library_id) VALUES (?, ?)",
                teenUserId,
                libA.getId()
        );
        SessionCookies teenSession = login("teenuser", "pass1234");

        // 1. Library list excludes libB
        mockMvc.perform(get("/api/libraries").cookie(teenSession.authCookie()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].watchPath").doesNotExist())
                .andExpect(jsonPath("$[0].watchPaths", hasSize(0)))
                .andExpect(jsonPath("$[0].id").value(libA.getId()));

        // 2. Series list (SmartFilterService) excludes sAdult and sOtherLib
        mockMvc.perform(get("/api/series").cookie(teenSession.authCookie()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(2)))
                .andExpect(jsonPath("$[*].title", containsInAnyOrder("전체이용가 작품", "청소년 작품")));

        // 3. Dashboard excludes sAdult and sOtherLib
        mockMvc.perform(get("/api/dashboard").cookie(teenSession.authCookie()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.recentlyAdded[*].title", hasItem("전체이용가 작품")))
                .andExpect(jsonPath("$.recentlyAdded[*].title", not(hasItem("성인 작품"))))
                .andExpect(jsonPath("$.recentlyAdded[*].title", not(hasItem("타 라이브러리 작품"))));

        // 4. Direct series access blocked with 403, allowed series returns 200
        mockMvc.perform(get("/api/series/" + sTeen.getId()).cookie(teenSession.authCookie()))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/series/" + sAdult.getId()).cookie(teenSession.authCookie()))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/series/" + sOtherLib.getId()).cookie(teenSession.authCookie()))
                .andExpect(status().isForbidden());

        // 5. Direct chapter, pages, streaming, thumbnails blocked with 403
        mockMvc.perform(get("/api/chapters/" + chAdult.getId()).cookie(teenSession.authCookie()))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/chapters/" + chAdult.getId() + "/pages").cookie(teenSession.authCookie()))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/chapters/" + chAdult.getId() + "/pages/1").cookie(teenSession.authCookie()))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/chapters/" + chAdult.getId() + "/pages/1/thumbnail").cookie(teenSession.authCookie()))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/thumbnails/" + sAdult.getId() + "/" + chAdult.getId()).cookie(teenSession.authCookie()))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/thumbnails/" + adultCoverRel).cookie(teenSession.authCookie()))
                .andExpect(status().isForbidden());

        // 6. Bookmarks and WantToRead blocked with 403 for restricted content
        mockMvc.perform(post("/api/chapters/" + chAdult.getId() + "/bookmarks")
                        .cookie(teenSession.authCookie(), teenSession.xsrfCookie())
                        .header("X-XSRF-TOKEN", teenSession.xsrfCookie().getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"pageNumber\":1,\"label\":\"test\"}"))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/want-to-read/" + sAdult.getId())
                        .cookie(teenSession.authCookie(), teenSession.xsrfCookie())
                        .header("X-XSRF-TOKEN", teenSession.xsrfCookie().getValue()))
                .andExpect(status().isForbidden());

        // 7. ADMIN bypasses all restrictions
        mockMvc.perform(get("/api/series").cookie(adminCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(4)));
        mockMvc.perform(get("/api/series/" + sAdult.getId()).cookie(adminCookie))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/chapters/" + chAdult.getId()).cookie(adminCookie))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/thumbnails/" + sAdult.getId() + "/" + chAdult.getId()).cookie(adminCookie))
                .andExpect(status().isOk());
    }

    @Test
    void authCacheInvalidatedImmediatelyOnLogoutUpdateAndDelete() throws Exception {
        long userId = createUser("cacheuser", "pass1234", "USER", "ADULT");

        // 1. Logout invalidates cached tokenVersion immediately
        SessionCookies session1 = login("cacheuser", "pass1234");
        mockMvc.perform(get("/api/auth/me").cookie(session1.authCookie()))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/auth/logout")
                        .cookie(session1.authCookie(), session1.xsrfCookie())
                        .header("X-XSRF-TOKEN", session1.xsrfCookie().getValue()))
                .andExpect(status().isNoContent());

        mockMvc.perform(get("/api/auth/me").cookie(session1.authCookie()))
                .andExpect(status().isUnauthorized());

        // 2. Admin update (maxAgeRating change -> increments tokenVersion) invalidates cache immediately
        SessionCookies session2 = login("cacheuser", "pass1234");
        mockMvc.perform(get("/api/auth/me").cookie(session2.authCookie()))
                .andExpect(status().isOk());

        mockMvc.perform(put("/api/admin/users/" + userId)
                        .cookie(adminCookie, adminXsrf)
                        .header("X-XSRF-TOKEN", adminXsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"maxAgeRating\":\"TEEN\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.maxAgeRating").value("TEEN"));

        mockMvc.perform(get("/api/auth/me").cookie(session2.authCookie()))
                .andExpect(status().isUnauthorized());

        // 3. Admin delete user invalidates cache immediately
        SessionCookies session3 = login("cacheuser", "pass1234");
        mockMvc.perform(get("/api/auth/me").cookie(session3.authCookie()))
                .andExpect(status().isOk());

        mockMvc.perform(delete("/api/admin/users/" + userId)
                        .cookie(adminCookie, adminXsrf)
                        .header("X-XSRF-TOKEN", adminXsrf.getValue()))
                .andExpect(status().isNoContent());

        mockMvc.perform(get("/api/auth/me").cookie(session3.authCookie()))
                .andExpect(status().isUnauthorized());
    }

    private long createUser(String username, String password, String role, String maxAgeRating) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/admin/users")
                        .cookie(adminCookie, adminXsrf)
                        .header("X-XSRF-TOKEN", adminXsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "username", username,
                                "password", password,
                                "role", role,
                                "maxAgeRating", maxAgeRating
                        ))))
                .andExpect(status().isCreated())
                .andReturn();
        JsonNode json = objectMapper.readTree(result.getResponse().getContentAsString());
        return json.get("id").asLong();
    }

    private SessionCookies login(String username, String password) throws Exception {
        MvcResult loginResult = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "username", username,
                                "password", password
                        ))))
                .andExpect(status().isOk())
                .andReturn();
        Cookie authCookie = extractCookieByName(loginResult, JwtTokenService.AUTH_COOKIE_NAME);
        assertThat(authCookie).isNotNull();

        MvcResult meResult = mockMvc.perform(get("/api/auth/me").cookie(authCookie))
                .andExpect(status().isOk())
                .andReturn();
        Cookie xsrfCookie = extractCookieByName(meResult, "XSRF-TOKEN");
        assertThat(xsrfCookie).isNotNull();
        return new SessionCookies(authCookie, xsrfCookie);
    }

    private String libraryPayload(String name, String watchPath, List<String> watchPaths) throws Exception {
        Map<String, Object> body = new java.util.LinkedHashMap<>();
        body.put("name", name);
        body.put("type", "MANGA");
        body.put("groupingMode", "AUTO_SERIES");
        body.put("defaultStorageType", "LOCAL");
        if (watchPath != null) {
            body.put("watchPath", watchPath);
        }
        if (watchPaths != null) {
            body.put("watchPaths", watchPaths);
        }
        body.put("deleteSourceAfterIngest", false);
        return objectMapper.writeValueAsString(body);
    }

    private LibraryEntity createLibrary(String name) {
        LibraryEntity lib = new LibraryEntity();
        lib.setName(name);
        lib.setType("MANGA");
        lib.setGroupingMode("AUTO_SERIES");
        lib.setDefaultStorageType("LOCAL");
        return libraryRepository.save(lib);
    }

    private SeriesEntity createSeries(long libraryId, String title, String ageRating) {
        SeriesEntity series = new SeriesEntity();
        series.setLibraryId(libraryId);
        series.setTitle(title);
        series.setSortTitle(title.toLowerCase());
        series.setPublicationStatus("ONGOING");
        series.setAgeRating(ageRating);
        return seriesRepository.save(series);
    }

    private VolumeEntity createVolume(long seriesId, double volumeNumber) {
        VolumeEntity vol = new VolumeEntity();
        vol.setSeriesId(seriesId);
        vol.setVolumeNumber(volumeNumber);
        vol.setName((int) volumeNumber + "권");
        return volumeRepository.save(vol);
    }

    private ChapterEntity createChapter(long libraryId, long seriesId, long volumeId, double chapterNumber, String title) {
        ChapterEntity ch = new ChapterEntity();
        ch.setLibraryId(libraryId);
        ch.setSeriesId(seriesId);
        ch.setVolumeId(volumeId);
        ch.setChapterNumber(chapterNumber);
        ch.setTitle(title);
        ch.setTotalPages(1);
        ch.setFileFormat("CBZ");
        ch.setStorageType("LOCAL");
        ch.setOriginalFilename("ch-" + UUID.randomUUID() + ".cbz");
        ch.setOriginalChecksum(UUID.randomUUID().toString().replace("-", ""));
        return chapterRepository.save(ch);
    }

    private ChapterPageEntity createPage(long chapterId, int pageNumber, String entryName) {
        ChapterPageEntity page = new ChapterPageEntity();
        page.setChapterId(chapterId);
        page.setPageNumber(pageNumber);
        page.setEntryName(entryName);
        return chapterPageRepository.save(page);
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

    private record SessionCookies(Cookie authCookie, Cookie xsrfCookie) {
    }
}
