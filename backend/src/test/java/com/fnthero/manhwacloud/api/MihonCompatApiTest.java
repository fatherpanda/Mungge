package com.fnthero.manhwacloud.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fnthero.manhwacloud.config.DataDirectoryInitializer;
import com.fnthero.manhwacloud.domain.ChapterEntity;
import com.fnthero.manhwacloud.domain.ChapterPageEntity;
import com.fnthero.manhwacloud.domain.ChapterPageRepository;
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
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.AfterEach;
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
class MihonCompatApiTest {

    private static final byte[] PNG_BYTES = new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A};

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
    private UserRepository userRepository;

    @Autowired
    private UserPermissionRepository permissionRepository;

    @Autowired
    private UserAuthCache userAuthCache;

    @Autowired
    private AuthController authController;

    @Autowired
    private LibraryRepository libraryRepository;

    @Autowired
    private SeriesRepository seriesRepository;

    @Autowired
    private VolumeRepository volumeRepository;

    @Autowired
    private ChapterRepository chapterRepository;

    @Autowired
    private ChapterPageRepository chapterPageRepository;

    @Autowired
    private ReadingProgressRepository progressRepository;

    private Cookie adminCookie;
    private Cookie adminXsrf;
    private long userId;
    private String userApiKey;
    private String adminApiKey;

    private long everyoneSeriesId;
    private long adultSeriesId;
    private long everyoneChapterId;
    private long adultChapterId;

    @BeforeEach
    void setUp() throws Exception {
        authController.resetLoginRateLimiter();
        progressRepository.deleteAll();
        chapterPageRepository.deleteAll();
        chapterRepository.deleteAll();
        volumeRepository.deleteAll();
        seriesRepository.deleteAll();
        libraryRepository.deleteAll();
        permissionRepository.deleteAll();
        userRepository.deleteAll();
        userAuthCache.invalidateAll();

        MvcResult setupResult = mockMvc.perform(post("/api/auth/setup")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"mihonadmin\",\"password\":\"adminpass123\"}"))
                .andExpect(status().isCreated())
                .andReturn();
        adminCookie = extractCookie(setupResult, JwtTokenService.AUTH_COOKIE_NAME);
        adminXsrf = fetchXsrf(adminCookie);

        MvcResult createUser = mockMvc.perform(post("/api/admin/users")
                        .cookie(adminCookie, adminXsrf)
                        .header("X-XSRF-TOKEN", adminXsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"mihonuser\",\"password\":\"userpass123\",\"role\":\"USER\",\"libraryAccessMode\":\"ALL\",\"maxAgeRating\":\"TEEN\"}"))
                .andExpect(status().isCreated())
                .andReturn();
        userId = objectMapper.readTree(createUser.getResponse().getContentAsString()).path("id").asLong();

        MvcResult loginResult = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"mihonuser\",\"password\":\"userpass123\"}"))
                .andExpect(status().isOk())
                .andReturn();
        Cookie userCookie = extractCookie(loginResult, JwtTokenService.AUTH_COOKIE_NAME);
        Cookie userXsrf = fetchXsrf(userCookie);

        userApiKey = issueMihonKey(userCookie, userXsrf);
        adminApiKey = issueMihonKey(adminCookie, adminXsrf);

        LibraryEntity library = new LibraryEntity();
        library.setName("Mihon Library");
        library.setWatchPath(tempDataDir.resolve("watch").toString());
        library.setDefaultStorageType("LOCAL");
        library = libraryRepository.save(library);

        Path thumbDir = tempDataDir.resolve("thumbnails").resolve("lib-" + library.getId());
        Files.createDirectories(thumbDir);
        String coverRelPath = "lib-" + library.getId() + "/cover.png";
        Files.write(tempDataDir.resolve("thumbnails").resolve(coverRelPath), PNG_BYTES);

        SeriesEntity everyone = new SeriesEntity();
        everyone.setLibraryId(library.getId());
        everyone.setTitle("Alpha Adventure");
        everyone.setSortTitle("Alpha Adventure");
        everyone.setAgeRating("EVERYONE");
        everyone.setCoverPath(coverRelPath);
        everyone = seriesRepository.save(everyone);
        everyoneSeriesId = everyone.getId();

        SeriesEntity adult = new SeriesEntity();
        adult.setLibraryId(library.getId());
        adult.setTitle("Secret Adult");
        adult.setSortTitle("Secret Adult");
        adult.setAgeRating("ADULT");
        adult = seriesRepository.save(adult);
        adultSeriesId = adult.getId();

        everyoneChapterId = createChapterWithPages(library.getId(), everyone.getId(), "alpha-ch1.cbz", coverRelPath, 10);
        adultChapterId = createChapterWithPages(library.getId(), adult.getId(), "adult-ch1.cbz", null, 5);
    }

    @AfterEach
    void tearDown() {
        authController.resetLoginRateLimiter();
    }

    @Test
    void authenticationAcceptsApiKeyAndBasicAuthAndRejectsInvalidKeys() throws Exception {
        // Missing key -> 401
        mockMvc.perform(get("/api/v1/users/me"))
                .andExpect(status().isUnauthorized());

        // Invalid key -> 401
        mockMvc.perform(get("/api/v1/users/me")
                        .header("X-API-Key", "invalid-key"))
                .andExpect(status().isUnauthorized());

        // Valid X-API-Key -> 200
        mockMvc.perform(get("/api/v1/users/me")
                        .header("X-API-Key", userApiKey))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value("mihonuser"))
                .andExpect(jsonPath("$.roles[0]").value("USER"));

        // Valid Basic Auth with key in password -> 200
        String basicPw = "Basic " + Base64.getEncoder()
                .encodeToString(("anything:" + userApiKey).getBytes(StandardCharsets.UTF_8));
        mockMvc.perform(get("/api/v1/users/me")
                        .header(HttpHeaders.AUTHORIZATION, basicPw))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value("mihonuser"));

        // Valid Basic Auth with key in username -> 200
        String basicUser = "Basic " + Base64.getEncoder()
                .encodeToString((userApiKey + ":ignored").getBytes(StandardCharsets.UTF_8));
        mockMvc.perform(get("/api/v1/users/me")
                        .header(HttpHeaders.AUTHORIZATION, basicUser))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value("mihonuser"));
    }

    @Test
    void revokedPermissionsReturn403() throws Exception {
        // Revoke all permissions for user
        setPermissions(userId, "[]");

        mockMvc.perform(get("/api/v1/users/me").header("X-API-Key", userApiKey))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/series").header("X-API-Key", userApiKey))
                .andExpect(status().isForbidden());

        // Grant only OPDS_ACCESS -> catalog 200, page streaming 403
        setPermissions(userId, "[\"OPDS_ACCESS\"]");

        mockMvc.perform(get("/api/v1/series").header("X-API-Key", userApiKey))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/books/" + everyoneChapterId + "/pages/1")
                        .header("X-API-Key", userApiKey))
                .andExpect(status().isForbidden());
    }

    @Test
    void ageRatingFilteringRestrictsSeriesAndBooks() throws Exception {
        // Regular user (TEEN) sees only Alpha Adventure
        mockMvc.perform(get("/api/v1/series").header("X-API-Key", userApiKey))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].name").value("Alpha Adventure"));

        mockMvc.perform(get("/api/v1/series/" + adultSeriesId).header("X-API-Key", userApiKey))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/books/" + adultChapterId).header("X-API-Key", userApiKey))
                .andExpect(status().isForbidden());

        // Admin sees both series
        mockMvc.perform(get("/api/v1/series").header("X-API-Key", adminApiKey))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(2));
    }

    @Test
    void seriesBooksPagesThumbnailAndReadProgressRoundTrip() throws Exception {
        // Search filter
        mockMvc.perform(get("/api/v1/series")
                        .param("search", "alpha")
                        .header("X-API-Key", adminApiKey))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.totalPages").value(1))
                .andExpect(jsonPath("$.number").value(0))
                .andExpect(jsonPath("$.content[0].id").value(String.valueOf(everyoneSeriesId)));

        // Series books
        mockMvc.perform(get("/api/v1/series/" + everyoneSeriesId + "/books")
                        .header("X-API-Key", userApiKey))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].id").value(String.valueOf(everyoneChapterId)))
                .andExpect(jsonPath("$.content[0].media.pagesCount").value(10));

        // Pages list
        mockMvc.perform(get("/api/v1/books/" + everyoneChapterId + "/pages")
                        .header("X-API-Key", userApiKey))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].number").value(1))
                .andExpect(jsonPath("$[0].mediaType").value("image/png"))
                .andExpect(jsonPath("$[0].width").value(800))
                .andExpect(jsonPath("$[0].height").value(1200));

        // Stream page 1
        mockMvc.perform(get("/api/v1/books/" + everyoneChapterId + "/pages/1")
                        .header("X-API-Key", userApiKey))
                .andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.IMAGE_PNG))
                .andExpect(content().bytes(PNG_BYTES));

        // Thumbnail
        mockMvc.perform(get("/api/v1/books/" + everyoneChapterId + "/thumbnail")
                        .header("X-API-Key", userApiKey))
                .andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.IMAGE_PNG))
                .andExpect(content().bytes(PNG_BYTES));

        // PATCH read-progress (no CSRF token required for /api/v1/**)
        mockMvc.perform(patch("/api/v1/books/" + everyoneChapterId + "/read-progress")
                        .header("X-API-Key", userApiKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"page\":5,\"completed\":false}"))
                .andExpect(status().isNoContent());

        ReadingProgressEntity saved = progressRepository.findById(new ReadingProgressId(userId, everyoneChapterId))
                .orElseThrow();
        assertThat(saved.getCurrentPage()).isEqualTo(5);
        assertThat(saved.isCompleted()).isFalse();

        // Read back via GET /api/v1/books/{id}
        mockMvc.perform(get("/api/v1/books/" + everyoneChapterId)
                        .header("X-API-Key", userApiKey))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.readProgress.page").value(5))
                .andExpect(jsonPath("$.readProgress.completed").value(false));

        // Mark completed
        mockMvc.perform(patch("/api/v1/books/" + everyoneChapterId + "/read-progress")
                        .header("X-API-Key", userApiKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"completed\":true}"))
                .andExpect(status().isNoContent());

        mockMvc.perform(get("/api/v1/books/" + everyoneChapterId)
                        .header("X-API-Key", userApiKey))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.readProgress.page").value(10))
                .andExpect(jsonPath("$.readProgress.completed").value(true));
    }

    private long createChapterWithPages(long libraryId, long seriesId, String filename, String coverPath, int totalPages)
            throws Exception {
        VolumeEntity volume = new VolumeEntity();
        volume.setSeriesId(seriesId);
        volume.setVolumeNumber(1.0);
        volume.setName("Volume 1");
        volume = volumeRepository.save(volume);

        Path cbz = tempDataDir.resolve(filename);
        try (OutputStream out = Files.newOutputStream(cbz); ZipOutputStream zip = new ZipOutputStream(out)) {
            zip.putNextEntry(new ZipEntry("001.png"));
            zip.write(PNG_BYTES);
            zip.closeEntry();
        }

        ChapterEntity chapter = new ChapterEntity();
        chapter.setLibraryId(libraryId);
        chapter.setSeriesId(seriesId);
        chapter.setVolumeId(volume.getId());
        chapter.setTitle("Chapter 1");
        chapter.setChapterNumber(1.0);
        chapter.setOriginalFilename(filename);
        chapter.setOriginalChecksum("sha256-" + filename);
        chapter.setFileFormat("CBZ");
        chapter.setStorageType("LOCAL");
        chapter.setLocalPath(cbz.toAbsolutePath().toString());
        chapter.setCoverPath(coverPath);
        chapter.setTotalPages(totalPages);
        chapter.setFileSize(Files.size(cbz));
        chapter = chapterRepository.save(chapter);

        ChapterPageEntity page = new ChapterPageEntity();
        page.setChapterId(chapter.getId());
        page.setPageNumber(1);
        page.setEntryName("001.png");
        page.setWidth(800);
        page.setHeight(1200);
        chapterPageRepository.save(page);

        return chapter.getId();
    }

    private void setPermissions(long targetUserId, String jsonArray) throws Exception {
        mockMvc.perform(put("/api/admin/users/" + targetUserId + "/permissions")
                        .cookie(adminCookie, adminXsrf)
                        .header("X-XSRF-TOKEN", adminXsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"permissions\":" + jsonArray + "}"))
                .andExpect(status().isOk());
    }

    private String issueMihonKey(Cookie cookie, Cookie xsrf) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/auth/keys/MIHON")
                        .cookie(cookie, xsrf)
                        .header("X-XSRF-TOKEN", xsrf.getValue()))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString()).path("apiKey").asText();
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
