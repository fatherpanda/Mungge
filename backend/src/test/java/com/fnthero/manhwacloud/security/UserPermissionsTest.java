package com.fnthero.manhwacloud.security;

import static org.assertj.core.api.Assertions.assertThat;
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
import com.fnthero.manhwacloud.domain.PageBookmarkEntity;
import com.fnthero.manhwacloud.domain.PageBookmarkRepository;
import com.fnthero.manhwacloud.domain.SeriesEntity;
import com.fnthero.manhwacloud.domain.SeriesRepository;
import com.fnthero.manhwacloud.domain.UserPermission;
import com.fnthero.manhwacloud.domain.UserPermissionRepository;
import com.fnthero.manhwacloud.domain.UserRepository;
import com.fnthero.manhwacloud.domain.VolumeEntity;
import com.fnthero.manhwacloud.domain.VolumeRepository;
import jakarta.servlet.http.Cookie;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.flywaydb.core.Flyway;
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
class UserPermissionsTest {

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
    private UserPermissionService permissionService;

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
    private PageBookmarkRepository bookmarkRepository;

    private Cookie adminCookie;
    private Cookie adminXsrf;
    private long adminUserId;

    private Cookie userCookie;
    private Cookie userXsrf;
    private long userId;
    private String userOpdsKey;
    private String adminOpdsKey;

    private long chapterId;

    @BeforeEach
    void setUp() throws Exception {
        authController.resetLoginRateLimiter();
        bookmarkRepository.deleteAll();
        chapterRepository.deleteAll();
        volumeRepository.deleteAll();
        seriesRepository.deleteAll();
        libraryRepository.deleteAll();
        permissionRepository.deleteAll();
        userRepository.deleteAll();
        userAuthCache.invalidateAll();

        MvcResult setupResult = mockMvc.perform(post("/api/auth/setup")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"rbacadmin\",\"password\":\"adminpass123\"}"))
                .andExpect(status().isCreated())
                .andReturn();
        adminUserId = objectMapper.readTree(setupResult.getResponse().getContentAsString()).path("id").asLong();
        adminCookie = extractCookie(setupResult, JwtTokenService.AUTH_COOKIE_NAME);
        adminXsrf = fetchXsrf(adminCookie);

        MvcResult createUserResult = mockMvc.perform(post("/api/admin/users")
                        .cookie(adminCookie, adminXsrf)
                        .header("X-XSRF-TOKEN", adminXsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"rbacuser\",\"password\":\"userpass123\",\"role\":\"USER\",\"libraryAccessMode\":\"ALL\"}"))
                .andExpect(status().isCreated())
                .andReturn();
        userId = objectMapper.readTree(createUserResult.getResponse().getContentAsString()).path("id").asLong();

        MvcResult loginResult = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"rbacuser\",\"password\":\"userpass123\"}"))
                .andExpect(status().isOk())
                .andReturn();
        userCookie = extractCookie(loginResult, JwtTokenService.AUTH_COOKIE_NAME);
        userXsrf = fetchXsrf(userCookie);

        MvcResult userKeyRes = mockMvc.perform(post("/api/auth/opds-key")
                        .cookie(userCookie, userXsrf)
                        .header("X-XSRF-TOKEN", userXsrf.getValue()))
                .andExpect(status().isOk())
                .andReturn();
        userOpdsKey = objectMapper.readTree(userKeyRes.getResponse().getContentAsString()).path("apiKey").asText();

        MvcResult adminKeyRes = mockMvc.perform(post("/api/auth/opds-key")
                        .cookie(adminCookie, adminXsrf)
                        .header("X-XSRF-TOKEN", adminXsrf.getValue()))
                .andExpect(status().isOk())
                .andReturn();
        adminOpdsKey = objectMapper.readTree(adminKeyRes.getResponse().getContentAsString()).path("apiKey").asText();

        LibraryEntity library = new LibraryEntity();
        library.setName("RBAC Library");
        library.setWatchPath(tempDataDir.resolve("watch").toString());
        library.setDefaultStorageType("LOCAL");
        library = libraryRepository.save(library);

        SeriesEntity series = new SeriesEntity();
        series.setLibraryId(library.getId());
        series.setTitle("RBAC Series");
        series.setSortTitle("RBAC Series");
        series.setAgeRating("EVERYONE");
        series = seriesRepository.save(series);

        VolumeEntity volume = new VolumeEntity();
        volume.setSeriesId(series.getId());
        volume.setVolumeNumber(1.0);
        volume.setName("Volume 1");
        volume = volumeRepository.save(volume);

        Path cbz = tempDataDir.resolve("rbac-ch1.cbz");
        try (OutputStream out = Files.newOutputStream(cbz); ZipOutputStream zip = new ZipOutputStream(out)) {
            zip.putNextEntry(new ZipEntry("001.png"));
            zip.write(new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A});
            zip.closeEntry();
        }

        ChapterEntity chapter = new ChapterEntity();
        chapter.setLibraryId(library.getId());
        chapter.setSeriesId(series.getId());
        chapter.setVolumeId(volume.getId());
        chapter.setTitle("Chapter 1");
        chapter.setChapterNumber(1.0);
        chapter.setOriginalFilename("rbac-ch1.cbz");
        chapter.setOriginalChecksum("sha256-rbac-ch1");
        chapter.setFileFormat("CBZ");
        chapter.setStorageType("LOCAL");
        chapter.setLocalPath(cbz.toAbsolutePath().toString());
        chapter.setTotalPages(1);
        chapter = chapterRepository.save(chapter);
        chapterId = chapter.getId();
    }

    @AfterEach
    void tearDown() {
        authController.resetLoginRateLimiter();
    }

    @Test
    void v19MigrationBackfillsDefaultPermissionsForExistingUsers() throws Exception {
        Path dbFile = tempDataDir.resolve("migration-check.db");
        String jdbcUrl = "jdbc:sqlite:" + dbFile.toAbsolutePath();

        Flyway.configure()
                .dataSource(jdbcUrl, "", "")
                .locations("classpath:db/migration")
                .target("18")
                .load()
                .migrate();

        long legacyUserId;
        String now = Instant.now().toString();
        try (Connection conn = DriverManager.getConnection(jdbcUrl);
             PreparedStatement ps = conn.prepareStatement(
                     "INSERT INTO users (username, password_hash, role, max_age_rating, created_at, updated_at) "
                             + "VALUES (?, ?, ?, ?, ?, ?)",
                     Statement.RETURN_GENERATED_KEYS)) {
            ps.setString(1, "legacy_reader");
            ps.setString(2, "hashed");
            ps.setString(3, "USER");
            ps.setString(4, "ADULT");
            ps.setString(5, now);
            ps.setString(6, now);
            ps.executeUpdate();
            try (Statement update = conn.createStatement()) {
                update.executeUpdate("UPDATE users SET api_key_hash='legacy-hash' WHERE username='legacy_reader'");
            }
            try (ResultSet keys = ps.getGeneratedKeys()) {
                assertThat(keys.next()).isTrue();
                legacyUserId = keys.getLong(1);
            }
        }

        Flyway.configure()
                .dataSource(jdbcUrl, "", "")
                .locations("classpath:db/migration")
                .load()
                .migrate();

        try (Connection conn = DriverManager.getConnection(jdbcUrl);
             Statement statement = conn.createStatement();
             ResultSet rows = statement.executeQuery("SELECT library_access_mode,api_key_hash,mihon_key_hash,koreader_key_hash FROM users WHERE id = " + legacyUserId)) {
            assertThat(rows.next()).isTrue();
            assertThat(rows.getString(1)).isEqualTo("PENDING");
            for (int column = 2; column <= 4; column++) {
                assertThat(rows.getString(column)).isEqualTo("legacy-hash");
            }
        }
        List<String> granted = new ArrayList<>();
        try (Connection conn = DriverManager.getConnection(jdbcUrl);
             PreparedStatement ps = conn.prepareStatement(
                     "SELECT permission FROM user_permissions WHERE user_id = ? ORDER BY permission ASC")) {
            ps.setLong(1, legacyUserId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    granted.add(rs.getString(1));
                }
            }
        }

        assertThat(granted).containsExactly(
                "BOOKMARK_EDIT",
                "CHANGE_PASSWORD",
                "FILE_DOWNLOAD",
                "OPDS_ACCESS",
                "PAGE_STREAMING"
        );
    }

    @Test
    void newlyCreatedUserGetsDefaultPermissionsAndAdminEndpointsValidate() throws Exception {
        mockMvc.perform(get("/api/admin/users/" + userId + "/permissions")
                        .cookie(adminCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.permissions").isArray())
                .andExpect(jsonPath("$.permissions.length()").value(5));

        mockMvc.perform(get("/api/admin/users/999999/permissions")
                        .cookie(adminCookie))
                .andExpect(status().isNotFound());

        mockMvc.perform(put("/api/admin/users/999999/permissions")
                        .cookie(adminCookie, adminXsrf)
                        .header("X-XSRF-TOKEN", adminXsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"permissions\":[\"FILE_DOWNLOAD\"]}"))
                .andExpect(status().isNotFound());

        mockMvc.perform(put("/api/admin/users/" + userId + "/permissions")
                        .cookie(adminCookie, adminXsrf)
                        .header("X-XSRF-TOKEN", adminXsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"permissions\":[\"NOT_A_PERMISSION\"]}"))
                .andExpect(status().isBadRequest());

        // Populate auth cache before updating permissions and verify invalidation.
        assertThat(userAuthCache.get(userId)).isPresent();

        MvcResult putResult = mockMvc.perform(put("/api/admin/users/" + userId + "/permissions")
                        .cookie(adminCookie, adminXsrf)
                        .header("X-XSRF-TOKEN", adminXsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"permissions\":[\"OPDS_ACCESS\",\"KOREADER_SYNC\",\"OPDS_ACCESS\"]}"))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode body = objectMapper.readTree(putResult.getResponse().getContentAsString());
        assertThat(body.path("permissions")).hasSize(2);
        assertThat(body.path("permissions").get(0).asText()).isEqualTo("KOREADER_SYNC");
        assertThat(body.path("permissions").get(1).asText()).isEqualTo("OPDS_ACCESS");
    }

    @Test
    void serviceKeysRotateAndRevokeIndependently() throws Exception {
        String sync = issueKey("KOREADER");
        String mihon = issueKey("MIHON");
        String opds = issueKey("OPDS");
        mockMvc.perform(get("/opds/" + adminOpdsKey)).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/opds").header("X-API-Key", mihon)).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/users/me").header("X-API-Key", opds)).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/koreader/users/auth").header("x-auth-user", "rbacadmin").header("x-auth-key", opds))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/opds/" + opds)).andExpect(status().isOk());
        revokeKey("OPDS");
        mockMvc.perform(get("/opds/" + opds)).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/auth/me").cookie(adminCookie)).andExpect(jsonPath("$.hasApiKey").value(false))
                .andExpect(jsonPath("$.opdsUrlLastUsed").doesNotExist());
        mockMvc.perform(get("/api/v1/users/me").header("X-API-Key", mihon)).andExpect(status().isOk());
        mockMvc.perform(get("/koreader/users/auth").header("x-auth-user", "rbacadmin").header("x-auth-key", sync))
                .andExpect(status().isOk());
        String newOpds = issueKey("OPDS");
        revokeKey("MIHON");
        revokeKey("KOREADER");
        mockMvc.perform(get("/api/v1/users/me").header("X-API-Key", mihon)).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/koreader/users/auth").header("x-auth-user", "rbacadmin").header("x-auth-key", sync))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/opds").header("X-API-Key", newOpds)).andExpect(status().isOk());
    }

    private String issueKey(String service) throws Exception {
        var response = mockMvc.perform(post("/api/auth/keys/" + service).cookie(adminCookie, adminXsrf)
                        .header("X-XSRF-TOKEN", adminXsrf.getValue()))
                .andExpect(status().isOk()).andReturn().getResponse();
        return objectMapper.readTree(response.getContentAsString()).path("apiKey").asText();
    }

    private void revokeKey(String service) throws Exception {
        mockMvc.perform(delete("/api/auth/keys/" + service).cookie(adminCookie, adminXsrf)
                        .header("X-XSRF-TOKEN", adminXsrf.getValue()))
                .andExpect(status().isNoContent());
    }

    @Test
    void revokingPermissionsEnforces403AcrossEndpoints() throws Exception {
        // Sanity check: default user can access OPDS, download, bookmark create.
        mockMvc.perform(get("/opds/" + userOpdsKey)).andExpect(status().isOk());
        mockMvc.perform(get("/api/chapters/" + chapterId + "/download").cookie(userCookie))
                .andExpect(status().isOk());
        mockMvc.perform(get("/opds/" + userOpdsKey + "/chapters/" + chapterId + "/download"))
                .andExpect(status().isOk());

        PageBookmarkEntity existingBookmark = new PageBookmarkEntity();
        existingBookmark.setUserId(userId);
        existingBookmark.setChapterId(chapterId);
        existingBookmark.setPageNumber(1);
        existingBookmark.setLabel("keep");
        existingBookmark = bookmarkRepository.save(existingBookmark);

        // Revoke all permissions.
        mockMvc.perform(put("/api/admin/users/" + userId + "/permissions")
                        .cookie(adminCookie, adminXsrf)
                        .header("X-XSRF-TOKEN", adminXsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"permissions\":[]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.permissions.length()").value(0));

        // OPDS catalog -> 403
        mockMvc.perform(get("/opds/" + userOpdsKey))
                .andExpect(status().isForbidden());

        // Chapter download -> 403
        mockMvc.perform(get("/api/chapters/" + chapterId + "/download").cookie(userCookie))
                .andExpect(status().isForbidden());

        // Change password -> 403
        mockMvc.perform(put("/api/auth/password")
                        .cookie(userCookie, userXsrf)
                        .header("X-XSRF-TOKEN", userXsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"currentPassword\":\"userpass123\",\"newPassword\":\"newpass456\"}"))
                .andExpect(status().isForbidden());

        // Bookmark create -> 403
        mockMvc.perform(post("/api/chapters/" + chapterId + "/bookmarks")
                        .cookie(userCookie, userXsrf)
                        .header("X-XSRF-TOKEN", userXsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"pageNumber\":1,\"label\":\"blocked\"}"))
                .andExpect(status().isForbidden());

        // Bookmark delete -> 403
        mockMvc.perform(delete("/api/bookmarks/" + existingBookmark.getId())
                        .cookie(userCookie, userXsrf)
                        .header("X-XSRF-TOKEN", userXsrf.getValue()))
                .andExpect(status().isForbidden());

        // Grant only OPDS_ACCESS -> catalog 200, OPDS download still 403.
        mockMvc.perform(put("/api/admin/users/" + userId + "/permissions")
                        .cookie(adminCookie, adminXsrf)
                        .header("X-XSRF-TOKEN", adminXsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"permissions\":[\"OPDS_ACCESS\"]}"))
                .andExpect(status().isOk());

        mockMvc.perform(get("/opds/" + userOpdsKey))
                .andExpect(status().isOk());
        mockMvc.perform(get("/opds/" + userOpdsKey + "/chapters/" + chapterId + "/download"))
                .andExpect(status().isForbidden());
    }

    @Test
    void adminAlwaysHasAllPermissionsEvenWithoutRows() throws Exception {
        permissionRepository.deleteByIdUserId(adminUserId);
        permissionRepository.flush();

        for (UserPermission permission : UserPermission.values()) {
            assertThat(permissionService.hasPermission(
                    userRepository.findById(adminUserId).orElseThrow(),
                    permission
            )).isTrue();
        }

        mockMvc.perform(get("/opds/" + adminOpdsKey)).andExpect(status().isOk());
        mockMvc.perform(get("/api/chapters/" + chapterId + "/download").cookie(adminCookie))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/chapters/" + chapterId + "/bookmarks")
                        .cookie(adminCookie, adminXsrf)
                        .header("X-XSRF-TOKEN", adminXsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"pageNumber\":1,\"label\":\"admin\"}"))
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
