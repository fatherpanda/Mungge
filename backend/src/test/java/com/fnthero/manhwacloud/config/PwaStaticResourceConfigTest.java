package com.fnthero.manhwacloud.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.web.server.MimeMappings;
import org.springframework.boot.web.servlet.server.AbstractServletWebServerFactory;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class PwaStaticResourceConfigTest {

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
    private PwaStaticResourceConfig pwaStaticResourceConfig;

    @Test
    void registersWebManifestMimeType() {
        TestServletWebServerFactory factory = new TestServletWebServerFactory();
        pwaStaticResourceConfig.webManifestMimeTypeCustomizer().customize(factory);
        MimeMappings mappings = factory.getMimeMappings();
        assertThat(mappings.get("webmanifest")).isEqualTo("application/manifest+json");
    }

    @Test
    void pwaStaticPathsAreNotBlockedBySecurity() throws Exception {
        for (String path : new String[]{
                "/manifest.webmanifest",
                "/sw.js",
                "/apple-touch-icon.png",
                "/icons/icon-192.png"
        }) {
            int status = mockMvc.perform(get(path)).andReturn().getResponse().getStatus();
            assertThat(status)
                    .as("Expected %s not to be blocked by auth", path)
                    .isNotIn(401, 403);
        }
    }

    private static final class TestServletWebServerFactory extends AbstractServletWebServerFactory {
        @Override
        public org.springframework.boot.web.server.WebServer getWebServer(
                org.springframework.boot.web.servlet.ServletContextInitializer... initializers) {
            throw new UnsupportedOperationException();
        }
    }
}
