package com.fnthero.manhwacloud.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fnthero.manhwacloud.api.GlobalExceptionHandler;
import com.fnthero.manhwacloud.config.DataDirectoryInitializer;
import com.fnthero.manhwacloud.domain.UserEntity;
import com.fnthero.manhwacloud.domain.UserRepository;
import jakarta.servlet.http.Cookie;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class P1SecurityAndOpsTest {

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
    private UserAuthCache userAuthCache;

    @Autowired
    private AuthController authController;

    @Autowired
    private GlobalExceptionHandler globalExceptionHandler;

    private Cookie adminCookie;
    private Cookie adminXsrf;
    private long adminUserId;

    @BeforeEach
    void setUp() throws Exception {
        authController.resetLoginRateLimiter();
        userRepository.deleteAll();
        userAuthCache.invalidateAll();

        MvcResult setupResult = mockMvc.perform(post("/api/auth/setup")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"p1admin\",\"password\":\"supersecret123\"}"))
                .andExpect(status().isCreated())
                .andReturn();

        JsonNode adminJson = objectMapper.readTree(setupResult.getResponse().getContentAsString());
        adminUserId = adminJson.path("id").asLong();
        adminCookie = extractCookie(setupResult, JwtTokenService.AUTH_COOKIE_NAME);
        assertThat(adminCookie).isNotNull();

        MvcResult meResult = mockMvc.perform(get("/api/auth/me").cookie(adminCookie))
                .andExpect(status().isOk())
                .andReturn();
        adminXsrf = extractCookie(meResult, "XSRF-TOKEN");
        assertThat(adminXsrf).isNotNull();
    }

    @AfterEach
    void tearDown() {
        authController.resetLoginRateLimiter();
    }

    @Test
    void lastAdminDemotionIsBlockedWith400() throws Exception {
        mockMvc.perform(put("/api/admin/users/" + adminUserId)
                        .cookie(adminCookie, adminXsrf)
                        .header("X-XSRF-TOKEN", adminXsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"role\":\"USER\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").isNotEmpty());

        UserEntity stillAdmin = userRepository.findById(adminUserId).orElseThrow();
        assertThat(stillAdmin.getRole()).isEqualTo("ADMIN");
    }

    @Test
    void passwordShorterThanSixCharsIsRejectedWith400OnCreateAndUpdate() throws Exception {
        // createUser with 5-char password -> 400
        mockMvc.perform(post("/api/admin/users")
                        .cookie(adminCookie, adminXsrf)
                        .header("X-XSRF-TOKEN", adminXsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"shortpw\",\"password\":\"12345\",\"role\":\"USER\",\"maxAgeRating\":\"ADULT\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").isNotEmpty());

        // create valid user with 6-char password -> 201
        MvcResult created = mockMvc.perform(post("/api/admin/users")
                        .cookie(adminCookie, adminXsrf)
                        .header("X-XSRF-TOKEN", adminXsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"validpw\",\"password\":\"123456\",\"role\":\"USER\",\"maxAgeRating\":\"ADULT\"}"))
                .andExpect(status().isCreated())
                .andReturn();
        long userId = objectMapper.readTree(created.getResponse().getContentAsString()).path("id").asLong();

        // updateUser with 5-char newPassword -> 400
        mockMvc.perform(put("/api/admin/users/" + userId)
                        .cookie(adminCookie, adminXsrf)
                        .header("X-XSRF-TOKEN", adminXsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"newPassword\":\"12345\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").isNotEmpty());
    }

    @Test
    void loginRateLimitReturns429AfterFifteenAttemptsPerMinute() throws Exception {
        String payload = "{\"username\":\"p1admin\",\"password\":\"wrong-password\"}";
        for (int i = 0; i < 15; i++) {
            mockMvc.perform(post("/api/auth/login")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(payload))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.message").isNotEmpty());
        }

        // 16th attempt within the 1-minute window -> 429 Too Many Requests
        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.message").isNotEmpty());
    }

    @Test
    void xsrfCookieSetsSameSiteLax() throws Exception {
        MvcResult meResult = mockMvc.perform(get("/api/auth/me").cookie(adminCookie))
                .andExpect(status().isOk())
                .andReturn();
        Cookie xsrfCookie = meResult.getResponse().getCookie("XSRF-TOKEN");
        assertThat(xsrfCookie).isNotNull();
        assertThat(xsrfCookie.getAttribute("SameSite")).isEqualTo("Lax");
    }

    @Test
    void globalExceptionHandlerReturnsStructuredMessageWithoutLeakingInternals() throws Exception {
        // HTTP integration: 404 ResponseStatusException -> {"message": "..."}
        mockMvc.perform(get("/api/chapters/999999").cookie(adminCookie))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").isNotEmpty());

        // Unit verification: internal paths and stack details are never leaked
        ResponseEntity<Map<String, String>> illegalArgResp =
                globalExceptionHandler.handleIllegalArgument(new IllegalArgumentException("/secret/internal/db/path"));
        assertThat(illegalArgResp.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(illegalArgResp.getBody()).containsKey("message");
        assertThat(illegalArgResp.getBody().get("message")).doesNotContain("/secret/internal");

        ResponseEntity<Map<String, String>> numberFmtResp =
                globalExceptionHandler.handleNumberFormat(new NumberFormatException("For input string: \"/etc/passwd\""));
        assertThat(numberFmtResp.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(numberFmtResp.getBody().get("message")).doesNotContain("/etc/passwd");

        ResponseEntity<Map<String, String>> integrityResp =
                globalExceptionHandler.handleDataIntegrityViolation(
                        new DataIntegrityViolationException("SQLITE_CONSTRAINT: users.username at /data/db/manhwa.db"));
        assertThat(integrityResp.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(integrityResp.getBody().get("message")).doesNotContain("SQLITE_CONSTRAINT");
        assertThat(integrityResp.getBody().get("message")).doesNotContain("/data/db");

        ResponseEntity<Map<String, String>> unexpectedResp =
                globalExceptionHandler.handleUnexpected(new RuntimeException("NullPointerException at /app/app.jar"));
        assertThat(unexpectedResp.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
        assertThat(unexpectedResp.getBody().get("message")).doesNotContain("NullPointerException");
        assertThat(unexpectedResp.getBody().get("message")).doesNotContain("/app/app.jar");
    }

    private static Cookie extractCookie(MvcResult result, String name) {
        Cookie direct = result.getResponse().getCookie(name);
        if (direct != null) {
            return direct;
        }
        for (String header : result.getResponse().getHeaders(HttpHeaders.SET_COOKIE)) {
            if (header.startsWith(name + "=")) {
                String value = header.substring((name + "=").length()).split(";", 2)[0];
                return new Cookie(name, value);
            }
        }
        return null;
    }
}
