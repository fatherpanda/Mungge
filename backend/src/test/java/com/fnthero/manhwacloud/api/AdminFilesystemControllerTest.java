package com.fnthero.manhwacloud.api;

import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fnthero.manhwacloud.config.DataDirectoryInitializer;
import com.fnthero.manhwacloud.security.JwtTokenService;
import jakarta.servlet.http.Cookie;
import java.nio.file.Files;
import java.nio.file.Path;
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
class AdminFilesystemControllerTest {

    @TempDir
    static Path tempDataDir;

    @DynamicPropertySource
    static void registerProperties(DynamicPropertyRegistry registry) {
        DataDirectoryInitializer.ensureDirectories(tempDataDir);
        registry.add("manhwa.data-dir", () -> tempDataDir.toAbsolutePath().toString());
    }

    @Autowired
    private MockMvc mockMvc;

    private Cookie adminCookie;

    @BeforeEach
    void setUp() throws Exception {
        Files.createDirectories(tempDataDir.resolve("watch/sub-a"));
        Files.createDirectories(tempDataDir.resolve("watch/sub-b"));
        Files.createDirectories(tempDataDir.resolve(".hidden-dir"));
        Files.createDirectories(tempDataDir.resolve("@eaDir"));
        Files.writeString(tempDataDir.resolve("regular-file.txt"), "not a directory");

        // Ensure admin exists and log in
        mockMvc.perform(post("/api/auth/setup")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"fsadmin\",\"password\":\"supersecret123\"}"));

        MvcResult loginResult = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"fsadmin\",\"password\":\"supersecret123\"}"))
                .andExpect(status().isOk())
                .andReturn();

        adminCookie = loginResult.getResponse().getCookie(JwtTokenService.AUTH_COOKIE_NAME);
    }

    @Test
    void listsSubdirectoriesExcludingHiddenAndEaDirAndSupportsSubpath() throws Exception {
        String rootStr = tempDataDir.toAbsolutePath().normalize().toString();
        String watchStr = tempDataDir.resolve("watch").toAbsolutePath().normalize().toString();

        mockMvc.perform(get("/api/admin/filesystem/dirs").cookie(adminCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.currentPath").value(rootStr))
                .andExpect(jsonPath("$.rootPath").value(rootStr))
                .andExpect(jsonPath("$.parentPath").value(nullValue()))
                .andExpect(jsonPath("$.directories[*].name", hasItem("watch")))
                .andExpect(jsonPath("$.directories[*].name", not(hasItem(".hidden-dir"))))
                .andExpect(jsonPath("$.directories[*].name", not(hasItem("@eaDir"))))
                .andExpect(jsonPath("$.directories[*].name", not(hasItem("regular-file.txt"))));

        mockMvc.perform(get("/api/admin/filesystem/dirs")
                        .param("path", watchStr)
                        .cookie(adminCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.currentPath").value(watchStr))
                .andExpect(jsonPath("$.parentPath").value(rootStr))
                .andExpect(jsonPath("$.directories[0].name").value("sub-a"))
                .andExpect(jsonPath("$.directories[1].name").value("sub-b"));
    }

    @Test
    void blocksPathTraversalOutsideDataDirWith400() throws Exception {
        mockMvc.perform(get("/api/admin/filesystem/dirs")
                        .param("path", "../")
                        .cookie(adminCookie))
                .andExpect(status().isBadRequest());

        mockMvc.perform(get("/api/admin/filesystem/dirs")
                        .param("path", tempDataDir.toAbsolutePath().normalize().toString() + "/../../etc")
                        .cookie(adminCookie))
                .andExpect(status().isBadRequest());

        mockMvc.perform(get("/api/admin/filesystem/dirs")
                        .param("path", "/etc")
                        .cookie(adminCookie))
                .andExpect(status().isBadRequest());
    }

    @Test
    void requiresAuthentication() throws Exception {
        mockMvc.perform(get("/api/admin/filesystem/dirs"))
                .andExpect(status().isUnauthorized());
    }
}
