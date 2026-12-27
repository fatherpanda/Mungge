package com.fnthero.manhwacloud.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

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
import com.fnthero.manhwacloud.domain.UserPermissionRepository;
import com.fnthero.manhwacloud.domain.UserRepository;
import com.fnthero.manhwacloud.domain.VolumeEntity;
import com.fnthero.manhwacloud.domain.VolumeRepository;
import com.fnthero.manhwacloud.security.AuthController;
import com.fnthero.manhwacloud.security.JwtTokenService;
import com.fnthero.manhwacloud.security.UserAuthCache;
import jakarta.servlet.http.Cookie;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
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
class KoReaderSyncTest {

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
    private AuthController authController;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private UserPermissionRepository permissionRepository;

    @Autowired
    private UserAuthCache userAuthCache;

    @Autowired
    private LibraryRepository libraryRepository;

    @Autowired
    private SeriesRepository seriesRepository;

    @Autowired
    private VolumeRepository volumeRepository;

    @Autowired
    private ChapterRepository chapterRepository;

    @Autowired
    private ReadingProgressRepository readingProgressRepository;

    private Cookie adminCookie;
    private Cookie adminXsrf;
    private String adminSyncKey;

    private long userId;
    private String userSyncKey;

    private ChapterEntity everyoneChapter;
    private ChapterEntity checksumFallbackChapter;
    private ChapterEntity adultChapter;

    @BeforeEach
    void setUp() throws Exception {
        authController.resetLoginRateLimiter();
        readingProgressRepository.deleteAll();
        chapterRepository.deleteAll();
        volumeRepository.deleteAll();
        seriesRepository.deleteAll();
        libraryRepository.deleteAll();
        permissionRepository.deleteAll();
        userRepository.deleteAll();
        userAuthCache.invalidateAll();

        MvcResult setupResult = mockMvc.perform(post("/api/auth/setup")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"koadmin\",\"password\":\"adminpass123\"}"))
                .andExpect(status().isCreated())
                .andReturn();
        adminCookie = extractCookie(setupResult, JwtTokenService.AUTH_COOKIE_NAME);
        adminXsrf = fetchXsrf(adminCookie);

        MvcResult adminKeyRes = mockMvc.perform(post("/api/auth/keys/KOREADER")
                        .cookie(adminCookie, adminXsrf)
                        .header("X-XSRF-TOKEN", adminXsrf.getValue()))
                .andExpect(status().isOk())
                .andReturn();
        adminSyncKey = objectMapper.readTree(adminKeyRes.getResponse().getContentAsString()).path("apiKey").asText();

        MvcResult createUserResult = mockMvc.perform(post("/api/admin/users")
                        .cookie(adminCookie, adminXsrf)
                        .header("X-XSRF-TOKEN", adminXsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"kouser\",\"password\":\"userpass123\",\"role\":\"USER\",\"libraryAccessMode\":\"ALL\",\"maxAgeRating\":\"TEEN\"}"))
                .andExpect(status().isCreated())
                .andReturn();
        userId = objectMapper.readTree(createUserResult.getResponse().getContentAsString()).path("id").asLong();

        MvcResult loginResult = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"kouser\",\"password\":\"userpass123\"}"))
                .andExpect(status().isOk())
                .andReturn();
        Cookie userCookie = extractCookie(loginResult, JwtTokenService.AUTH_COOKIE_NAME);
        Cookie userXsrf = fetchXsrf(userCookie);

        MvcResult userKeyRes = mockMvc.perform(post("/api/auth/keys/KOREADER")
                        .cookie(userCookie, userXsrf)
                        .header("X-XSRF-TOKEN", userXsrf.getValue()))
                .andExpect(status().isOk())
                .andReturn();
        userSyncKey = objectMapper.readTree(userKeyRes.getResponse().getContentAsString()).path("apiKey").asText();

        LibraryEntity library = new LibraryEntity();
        library.setName("KOReader Library");
        library.setWatchPath(tempDataDir.resolve("watch").toString());
        library.setDefaultStorageType("LOCAL");
        library = libraryRepository.save(library);

        SeriesEntity everyoneSeries = new SeriesEntity();
        everyoneSeries.setLibraryId(library.getId());
        everyoneSeries.setTitle("Safe Series");
        everyoneSeries.setSortTitle("Safe Series");
        everyoneSeries.setAgeRating("EVERYONE");
        everyoneSeries = seriesRepository.save(everyoneSeries);

        VolumeEntity everyoneVol = new VolumeEntity();
        everyoneVol.setSeriesId(everyoneSeries.getId());
        everyoneVol.setVolumeNumber(1.0);
        everyoneVol.setName("Vol 1");
        everyoneVol = volumeRepository.save(everyoneVol);

        everyoneChapter = new ChapterEntity();
        everyoneChapter.setLibraryId(library.getId());
        everyoneChapter.setSeriesId(everyoneSeries.getId());
        everyoneChapter.setVolumeId(everyoneVol.getId());
        everyoneChapter.setTitle("Safe Ch 1");
        everyoneChapter.setChapterNumber(1.0);
        everyoneChapter.setOriginalFilename("safe-1.cbz");
        everyoneChapter.setOriginalChecksum("sha256-safe-1");
        everyoneChapter.setKoreaderHash("md5-partial-safe-1");
        everyoneChapter.setFileFormat("CBZ");
        everyoneChapter.setStorageType("LOCAL");
        everyoneChapter.setTotalPages(20);
        everyoneChapter = chapterRepository.save(everyoneChapter);

        checksumFallbackChapter = new ChapterEntity();
        checksumFallbackChapter.setLibraryId(library.getId());
        checksumFallbackChapter.setSeriesId(everyoneSeries.getId());
        checksumFallbackChapter.setVolumeId(everyoneVol.getId());
        checksumFallbackChapter.setTitle("Safe Ch 2");
        checksumFallbackChapter.setChapterNumber(2.0);
        checksumFallbackChapter.setOriginalFilename("safe-2.cbz");
        checksumFallbackChapter.setOriginalChecksum("sha256-safe-2");
        checksumFallbackChapter.setKoreaderHash(null);
        checksumFallbackChapter.setFileFormat("CBZ");
        checksumFallbackChapter.setStorageType("LOCAL");
        checksumFallbackChapter.setTotalPages(40);
        checksumFallbackChapter = chapterRepository.save(checksumFallbackChapter);

        SeriesEntity adultSeries = new SeriesEntity();
        adultSeries.setLibraryId(library.getId());
        adultSeries.setTitle("Adult Series");
        adultSeries.setSortTitle("Adult Series");
        adultSeries.setAgeRating("ADULT");
        adultSeries = seriesRepository.save(adultSeries);

        VolumeEntity adultVol = new VolumeEntity();
        adultVol.setSeriesId(adultSeries.getId());
        adultVol.setVolumeNumber(1.0);
        adultVol.setName("Vol 1");
        adultVol = volumeRepository.save(adultVol);

        adultChapter = new ChapterEntity();
        adultChapter.setLibraryId(library.getId());
        adultChapter.setSeriesId(adultSeries.getId());
        adultChapter.setVolumeId(adultVol.getId());
        adultChapter.setTitle("Adult Ch 1");
        adultChapter.setChapterNumber(1.0);
        adultChapter.setOriginalFilename("adult-1.cbz");
        adultChapter.setOriginalChecksum("sha256-adult-1");
        adultChapter.setKoreaderHash("md5-partial-adult-1");
        adultChapter.setFileFormat("CBZ");
        adultChapter.setStorageType("LOCAL");
        adultChapter.setTotalPages(10);
        adultChapter = chapterRepository.save(adultChapter);
    }

    @AfterEach
    void tearDown() {
        authController.resetLoginRateLimiter();
    }

    @Test
    void usersCreateIsDisabled() throws Exception {
        mockMvc.perform(post("/koreader/users/create")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"evil\",\"password\":\"123456\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void authValidatesHeadersAndKoReaderSyncPermission() throws Exception {
        // Missing headers -> 401
        mockMvc.perform(get("/koreader/users/auth"))
                .andExpect(status().isUnauthorized());

        // Wrong key -> 401
        mockMvc.perform(get("/koreader/users/auth")
                        .header("x-auth-user", "kouser")
                        .header("x-auth-key", "wrong-key"))
                .andExpect(status().isUnauthorized());

        // Default USER does NOT have KOREADER_SYNC -> 403
        mockMvc.perform(get("/koreader/users/auth")
                        .header("x-auth-user", "kouser")
                        .header("x-auth-key", userSyncKey))
                .andExpect(status().isForbidden());

        // ADMIN always allowed -> 200 {"authorized":"OK"}
        mockMvc.perform(get("/koreader/users/auth")
                        .header("x-auth-user", "koadmin")
                        .header("x-auth-key", adminSyncKey))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.authorized").value("OK"));

        // Grant KOREADER_SYNC -> 200 {"authorized":"OK"}
        grantKoReaderSyncPermission(userId);
        mockMvc.perform(get("/koreader/users/auth")
                        .header("x-auth-user", "kouser")
                        .header("x-auth-key", userSyncKey))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.authorized").value("OK"));
    }

    @Test
    void progressRoundTripByKoReaderHashAndCompletionThreshold() throws Exception {
        grantKoReaderSyncPermission(userId);

        // No progress yet -> {}
        mockMvc.perform(get("/koreader/syncs/progress/md5-partial-safe-1")
                        .header("x-auth-user", "kouser")
                        .header("x-auth-key", userSyncKey))
                .andExpect(status().isOk())
                .andExpect(content().json("{}", true));

        // Unknown document -> {}
        mockMvc.perform(get("/koreader/syncs/progress/does-not-exist")
                        .header("x-auth-user", "kouser")
                        .header("x-auth-key", userSyncKey))
                .andExpect(status().isOk())
                .andExpect(content().json("{}", true));

        // PUT 50% progress on 20-page chapter -> currentPage 10, not completed
        mockMvc.perform(put("/koreader/syncs/progress")
                        .header("x-auth-user", "kouser")
                        .header("x-auth-key", userSyncKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "document": "md5-partial-safe-1",
                                  "progress": "10",
                                  "percentage": 0.5,
                                  "device": "Kindle",
                                  "device_id": "abc123"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.document").value("md5-partial-safe-1"))
                .andExpect(jsonPath("$.timestamp").isNumber());

        ReadingProgressEntity saved = readingProgressRepository
                .findById(new ReadingProgressId(userId, everyoneChapter.getId()))
                .orElseThrow();
        assertThat(saved.getCurrentPage()).isEqualTo(10);
        assertThat(saved.getTotalPages()).isEqualTo(20);
        assertThat(saved.isCompleted()).isFalse();

        mockMvc.perform(get("/koreader/syncs/progress/md5-partial-safe-1")
                        .header("x-auth-user", "kouser")
                        .header("x-auth-key", userSyncKey))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.document").value("md5-partial-safe-1"))
                .andExpect(jsonPath("$.progress").value("10"))
                .andExpect(jsonPath("$.percentage").value(0.5))
                .andExpect(jsonPath("$.device").isNotEmpty())
                .andExpect(jsonPath("$.device_id").isNotEmpty())
                .andExpect(jsonPath("$.timestamp").isNumber());

        // PUT 0.99 progress -> marked completed, currentPage = totalPages (20), percentage = 1.0
        mockMvc.perform(put("/koreader/syncs/progress")
                        .header("x-auth-user", "kouser")
                        .header("x-auth-key", userSyncKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "document": "md5-partial-safe-1",
                                  "progress": "20",
                                  "percentage": 0.99,
                                  "device": "Kindle",
                                  "device_id": "abc123"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.document").value("md5-partial-safe-1"));

        ReadingProgressEntity completed = readingProgressRepository
                .findById(new ReadingProgressId(userId, everyoneChapter.getId()))
                .orElseThrow();
        assertThat(completed.isCompleted()).isTrue();
        assertThat(completed.getCompletedAt()).isNotBlank();
        assertThat(completed.getCurrentPage()).isEqualTo(20);

        mockMvc.perform(get("/koreader/syncs/progress/md5-partial-safe-1")
                        .header("x-auth-user", "kouser")
                        .header("x-auth-key", userSyncKey))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.percentage").value(1.0));
    }

    @Test
    void progressRoundTripFallsBackToOriginalChecksum() throws Exception {
        grantKoReaderSyncPermission(userId);

        mockMvc.perform(put("/koreader/syncs/progress")
                        .header("x-auth-user", "kouser")
                        .header("x-auth-key", userSyncKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "document": "sha256-safe-2",
                                  "progress": "10",
                                  "percentage": 0.25,
                                  "device": "Kobo",
                                  "device_id": "kobo-1"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.document").value("sha256-safe-2"));

        ReadingProgressEntity saved = readingProgressRepository
                .findById(new ReadingProgressId(userId, checksumFallbackChapter.getId()))
                .orElseThrow();
        assertThat(saved.getCurrentPage()).isEqualTo(10);
        assertThat(saved.isCompleted()).isFalse();

        mockMvc.perform(get("/koreader/syncs/progress/sha256-safe-2")
                        .header("x-auth-user", "kouser")
                        .header("x-auth-key", userSyncKey))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.document").value("sha256-safe-2"))
                .andExpect(jsonPath("$.progress").value("10"))
                .andExpect(jsonPath("$.percentage").value(0.25));
    }

    @Test
    void ageRestrictedChapterIsBlockedForTeenUser() throws Exception {
        grantKoReaderSyncPermission(userId);

        // PUT on ADULT chapter by TEEN user -> 403
        mockMvc.perform(put("/koreader/syncs/progress")
                        .header("x-auth-user", "kouser")
                        .header("x-auth-key", userSyncKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "document": "md5-partial-adult-1",
                                  "progress": "5",
                                  "percentage": 0.5,
                                  "device": "Kindle",
                                  "device_id": "abc123"
                                }
                                """))
                .andExpect(status().isForbidden());

        // GET on ADULT chapter by TEEN user -> 403
        mockMvc.perform(get("/koreader/syncs/progress/md5-partial-adult-1")
                        .header("x-auth-user", "kouser")
                        .header("x-auth-key", userSyncKey))
                .andExpect(status().isForbidden());

        // ADMIN can still sync ADULT chapter
        mockMvc.perform(put("/koreader/syncs/progress")
                        .header("x-auth-user", "koadmin")
                        .header("x-auth-key", adminSyncKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "document": "md5-partial-adult-1",
                                  "progress": "5",
                                  "percentage": 0.5,
                                  "device": "Kindle",
                                  "device_id": "admin-dev"
                                }
                                """))
                .andExpect(status().isOk());
    }

    private void grantKoReaderSyncPermission(long targetUserId) throws Exception {
        mockMvc.perform(put("/api/admin/users/" + targetUserId + "/permissions")
                        .cookie(adminCookie, adminXsrf)
                        .header("X-XSRF-TOKEN", adminXsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"permissions\":[\"KOREADER_SYNC\"]}"))
                .andExpect(status().isOk());
    }

    private Cookie fetchXsrf(Cookie authCookie) throws Exception {
        MvcResult meResult = mockMvc.perform(get("/api/auth/me").cookie(authCookie))
                .andExpect(status().isOk())
                .andReturn();
        Cookie xsrf = extractCookie(meResult, "XSRF-TOKEN");
        assertThat(xsrf).isNotNull();
        return xsrf;
    }

    private static Cookie extractCookie(MvcResult result, String name) {
        List<String> headers = result.getResponse().getHeaders("Set-Cookie");
        for (String header : headers) {
            if (header.startsWith(name + "=")) {
                String value = header.substring((name + "=").length()).split(";", 2)[0];
                return new Cookie(name, value);
            }
        }
        return null;
    }
}
