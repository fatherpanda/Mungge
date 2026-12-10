package com.fnthero.manhwacloud.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fnthero.manhwacloud.config.DataDirectoryInitializer;
import jakarta.servlet.http.Cookie;
import java.nio.file.Path;
import java.util.List;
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
class AuthAndApiIntegrationTest {

    @TempDir
    static Path tempDataDir;

    @DynamicPropertySource
    static void registerProperties(DynamicPropertyRegistry registry) {
        DataDirectoryInitializer.ensureDirectories(tempDataDir);
        registry.add("manhwa.data-dir", () -> tempDataDir.toAbsolutePath().toString());
    }

    @Autowired
    private MockMvc mockMvc;

    @Test
    void fullAuthLifecycleSetupBlockLoginProtectedApiAndLogoutTokenInvalidation() throws Exception {
        // 1. Before setup: setupRequired=true, authenticated=false
        mockMvc.perform(get("/api/auth/status"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.setupRequired").value(true))
                .andExpect(jsonPath("$.authenticated").value(false));

        // 2. Initial admin setup -> 201 Created + HttpOnly cookie
        MvcResult setupResult = mockMvc.perform(post("/api/auth/setup")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"admin\",\"password\":\"supersecret123\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.username").value("admin"))
                .andExpect(jsonPath("$.role").value("ADMIN"))
                .andReturn();

        List<String> setupCookies = setupResult.getResponse().getHeaders(HttpHeaders.SET_COOKIE);
        assertThat(setupCookies).anySatisfy(header -> {
            assertThat(header).contains(JwtTokenService.AUTH_COOKIE_NAME + "=");
            assertThat(header).containsIgnoringCase("HttpOnly");
            assertThat(header).containsIgnoringCase("SameSite=Lax");
        });

        // 3. Second setup attempt -> 403 Forbidden
        mockMvc.perform(post("/api/auth/setup")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"admin2\",\"password\":\"anothersecret123\"}"))
                .andExpect(status().isForbidden());

        // 4. Login -> 200 OK + HttpOnly auth cookie
        MvcResult loginResult = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"admin\",\"password\":\"supersecret123\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.username").value("admin"))
                .andReturn();

        Cookie authCookie = extractAuthCookie(loginResult);
        assertThat(authCookie).isNotNull();
        assertThat(authCookie.getValue()).isNotBlank();

        // 5. Access protected APIs with auth cookie -> 200 OK (and obtain XSRF-TOKEN cookie)
        MvcResult meResult = mockMvc.perform(get("/api/auth/me").cookie(authCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.username").value("admin"))
                .andReturn();

        mockMvc.perform(get("/api/dashboard").cookie(authCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.onDeck").isArray());

        mockMvc.perform(get("/api/libraries").cookie(authCookie))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/admin/cache/status").cookie(authCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.highWatermarkPercent").value(90));

        // 5b. Admin creates a standard user with a 6-char password & 1-char username -> login succeeds
        Cookie xsrfBeforeCreate = extractCookieByName(meResult, "XSRF-TOKEN");
        assertThat(xsrfBeforeCreate).isNotNull();
        mockMvc.perform(post("/api/admin/users")
                        .cookie(authCookie, xsrfBeforeCreate)
                        .header("X-XSRF-TOKEN", xsrfBeforeCreate.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"u\",\"password\":\"123456\",\"role\":\"USER\",\"maxAgeRating\":\"ADULT\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.username").value("u"))
                .andExpect(jsonPath("$.role").value("USER"));

        MvcResult createdUserLogin = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"u\",\"password\":\"123456\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.username").value("u"))
                .andExpect(jsonPath("$.role").value("USER"))
                .andReturn();

        Cookie createdUserCookie = extractAuthCookie(createdUserLogin);
        assertThat(createdUserCookie).isNotNull();
        MvcResult createdUserMe = mockMvc.perform(get("/api/auth/me").cookie(createdUserCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.username").value("u"))
                .andExpect(jsonPath("$.defaultLibraryView").value("grid"))
                .andReturn();

        Cookie userXsrf = extractCookieByName(createdUserMe, "XSRF-TOKEN");
        assertThat(userXsrf).isNotNull();
        mockMvc.perform(put("/api/auth/me/default-library-view")
                        .cookie(createdUserCookie, userXsrf)
                        .header("X-XSRF-TOKEN", userXsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"defaultLibraryView\":\"list\"}"))
                .andExpect(status().isNoContent());
        mockMvc.perform(put("/api/auth/me/default-library-view")
                        .cookie(createdUserCookie, userXsrf)
                        .header("X-XSRF-TOKEN", userXsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"defaultLibraryView\":\"compact\"}"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/auth/status").cookie(createdUserCookie))
                .andExpect(jsonPath("$.user.defaultLibraryView").value("list"));
        mockMvc.perform(get("/api/auth/me").cookie(authCookie))
                .andExpect(jsonPath("$.defaultLibraryView").value("grid"));

        // 6. Logout with CSRF Double-Submit Cookie -> 204 No Content & increments token_version
        Cookie xsrfCookie = extractCookieByName(meResult, "XSRF-TOKEN");
        assertThat(xsrfCookie).isNotNull();

        mockMvc.perform(post("/api/auth/logout")
                        .cookie(authCookie, xsrfCookie)
                        .header("X-XSRF-TOKEN", xsrfCookie.getValue()))
                .andExpect(status().isNoContent());

        // 7. Reusing the previously issued JWT cookie after logout -> 401 Unauthorized
        mockMvc.perform(get("/api/auth/me").cookie(authCookie))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(get("/api/dashboard").cookie(authCookie))
                .andExpect(status().isUnauthorized());
    }

    private static Cookie extractAuthCookie(MvcResult result) {
        return extractCookieByName(result, JwtTokenService.AUTH_COOKIE_NAME);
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
