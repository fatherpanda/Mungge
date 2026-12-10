package com.fnthero.manhwacloud.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fnthero.manhwacloud.config.DataDirectoryInitializer;
import com.fnthero.manhwacloud.domain.IngestJobEntity;
import com.fnthero.manhwacloud.domain.IngestJobRepository;
import com.fnthero.manhwacloud.domain.LibraryEntity;
import com.fnthero.manhwacloud.domain.LibraryFolderEntity;
import com.fnthero.manhwacloud.domain.LibraryFolderRepository;
import com.fnthero.manhwacloud.domain.LibraryRepository;
import com.fnthero.manhwacloud.ingest.IngestPersistenceHelper;
import com.fnthero.manhwacloud.security.JwtTokenService;
import jakarta.servlet.http.Cookie;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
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

@SpringBootTest(properties = {
        "manhwa.kavita.api-key=test-p2-kavita-key",
        "manhwa.ingest.initial-delay-ms=3600000"
})
@AutoConfigureMockMvc
@ActiveProfiles("test")
class P2FollowUpApiTest {

    private static final String KAVITA_KEY_HEADER = "x-api-key";
    private static final String KAVITA_KEY = "test-p2-kavita-key";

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
    private LibraryFolderRepository libraryFolderRepository;

    @Autowired
    private IngestJobRepository ingestJobRepository;

    @Autowired
    private IngestPersistenceHelper ingestPersistenceHelper;

    private Cookie adminCookie;

    @BeforeEach
    void setUp() throws Exception {
        ingestJobRepository.deleteAll();
        libraryFolderRepository.deleteAll();
        libraryRepository.deleteAll();

        mockMvc.perform(post("/api/auth/setup")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"p2admin\",\"password\":\"supersecret123\"}"));

        MvcResult loginResult = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"p2admin\",\"password\":\"supersecret123\"}"))
                .andExpect(status().isOk())
                .andReturn();

        adminCookie = extractCookieByName(loginResult, JwtTokenService.AUTH_COOKIE_NAME);
        assertThat(adminCookie).isNotNull();
    }

    @Test
    void ingestJobsPaginationOrdersLatestFirstWithoutDuplicatesAndReturnsEmptyBeyondEnd() throws Exception {
        LibraryEntity library = createLibrary("수집 작업 서재", "/watch/ingest");

        IngestJobEntity job1 = createIngestJob(library.getId(), "job-1.cbz", "2026-01-01T00:00:01Z");
        IngestJobEntity job2 = createIngestJob(library.getId(), "job-2.cbz", "2026-01-01T00:00:02Z");
        IngestJobEntity job3 = createIngestJob(library.getId(), "job-3.cbz", "2026-01-01T00:00:03Z");
        IngestJobEntity job4 = createIngestJob(library.getId(), "job-4.cbz", "2026-01-01T00:00:03Z");
        IngestJobEntity job5 = createIngestJob(library.getId(), "job-5.cbz", "2026-01-01T00:00:04Z");

        List<Long> expectedOrder = List.of(job5.getId(), job4.getId(), job3.getId(), job2.getId(), job1.getId());

        // Default query keeps JSON array format, latest-first order, and pagination headers
        MvcResult defaultRes = mockMvc.perform(get("/api/admin/ingest/jobs").cookie(adminCookie))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Total-Count", "5"))
                .andExpect(header().string("X-Has-More", "false"))
                .andExpect(jsonPath("$", hasSize(5)))
                .andReturn();
        assertThat(extractIds(defaultRes)).containsExactlyElementsOf(expectedOrder);

        // Page 1: offset=0, limit=2
        MvcResult page1Res = mockMvc.perform(get("/api/admin/ingest/jobs")
                        .param("limit", "2")
                        .param("offset", "0")
                        .cookie(adminCookie))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Total-Count", "5"))
                .andExpect(header().string("X-Has-More", "true"))
                .andExpect(jsonPath("$", hasSize(2)))
                .andReturn();
        List<Long> page1Ids = extractIds(page1Res);
        assertThat(page1Ids).containsExactly(job5.getId(), job4.getId());

        // Page 2: offset=2, limit=2
        MvcResult page2Res = mockMvc.perform(get("/api/admin/ingest/jobs")
                        .param("limit", "2")
                        .param("offset", "2")
                        .cookie(adminCookie))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Total-Count", "5"))
                .andExpect(header().string("X-Has-More", "true"))
                .andExpect(jsonPath("$", hasSize(2)))
                .andReturn();
        List<Long> page2Ids = extractIds(page2Res);
        assertThat(page2Ids).containsExactly(job3.getId(), job2.getId());

        // Page 3: offset=4, limit=2 (final partial page)
        MvcResult page3Res = mockMvc.perform(get("/api/admin/ingest/jobs")
                        .param("limit", "2")
                        .param("offset", "4")
                        .cookie(adminCookie))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Total-Count", "5"))
                .andExpect(header().string("X-Has-More", "false"))
                .andExpect(jsonPath("$", hasSize(1)))
                .andReturn();
        List<Long> page3Ids = extractIds(page3Res);
        assertThat(page3Ids).containsExactly(job1.getId());

        // Verify no duplicates across pages and exact full order
        List<Long> combined = new ArrayList<>();
        combined.addAll(page1Ids);
        combined.addAll(page2Ids);
        combined.addAll(page3Ids);
        Set<Long> uniqueIds = new HashSet<>(combined);
        assertThat(uniqueIds).hasSize(5);
        assertThat(combined).containsExactlyElementsOf(expectedOrder);

        // Beyond last page returns empty JSON array []
        mockMvc.perform(get("/api/admin/ingest/jobs")
                        .param("limit", "2")
                        .param("offset", "5")
                        .cookie(adminCookie))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Total-Count", "5"))
                .andExpect(header().string("X-Has-More", "false"))
                .andExpect(jsonPath("$", hasSize(0)));

        mockMvc.perform(get("/api/admin/ingest/jobs")
                        .param("limit", "2")
                        .param("offset", "50")
                        .cookie(adminCookie))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Total-Count", "5"))
                .andExpect(header().string("X-Has-More", "false"))
                .andExpect(jsonPath("$", hasSize(0)));

        // Negative offset clamps to 0
        MvcResult negativeOffsetRes = mockMvc.perform(get("/api/admin/ingest/jobs")
                        .param("limit", "2")
                        .param("offset", "-5")
                        .cookie(adminCookie))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Total-Count", "5"))
                .andExpect(header().string("X-Has-More", "true"))
                .andExpect(jsonPath("$", hasSize(2)))
                .andReturn();
        assertThat(extractIds(negativeOffsetRes)).containsExactly(job5.getId(), job4.getId());
    }

    @Test
    void kavitaLibrariesBatchWatchPathsPreservesFolderOrderAndWatchPathFallback() throws Exception {
        assertThat(ingestPersistenceHelper.getWatchPathsByLibraryIds(List.of())).isEmpty();

        LibraryEntity multiFolderLib = createLibrary("복수 폴더 서재", "/legacy/ignored");
        createLibraryFolder(multiFolderLib.getId(), "/watch/multi/z-first");
        createLibraryFolder(multiFolderLib.getId(), "   ");
        createLibraryFolder(multiFolderLib.getId(), "/watch/multi/a-second");

        LibraryEntity fallbackOnlyLib = createLibrary("폴백 전용 서재", "  /watch/fallback-only  ");

        LibraryEntity blankFolderFallbackLib = createLibrary("공백 폴더 폴백 서재", "/watch/blank-fallback");
        createLibraryFolder(blankFolderFallbackLib.getId(), "   ");

        LibraryEntity emptyLib = createLibrary("빈 경로 서재", "   ");

        MvcResult result = mockMvc.perform(get("/api/Library/libraries")
                        .header(KAVITA_KEY_HEADER, KAVITA_KEY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(4)))
                .andReturn();

        JsonNode root = objectMapper.readTree(result.getResponse().getContentAsString());
        Map<Long, List<String>> foldersByLibraryId = new HashMap<>();
        for (JsonNode item : root) {
            long id = item.get("id").asLong();
            List<String> folders = new ArrayList<>();
            for (JsonNode folderNode : item.get("folders")) {
                folders.add(folderNode.asText());
            }
            foldersByLibraryId.put(id, folders);
        }

        assertThat(foldersByLibraryId.get(multiFolderLib.getId()))
                .containsExactly("/watch/multi/z-first", "/watch/multi/a-second");
        assertThat(foldersByLibraryId.get(fallbackOnlyLib.getId()))
                .containsExactly("/watch/fallback-only");
        assertThat(foldersByLibraryId.get(blankFolderFallbackLib.getId()))
                .containsExactly("/watch/blank-fallback");
        assertThat(foldersByLibraryId.get(emptyLib.getId()))
                .isEmpty();
    }

    private LibraryEntity createLibrary(String name, String watchPath) {
        LibraryEntity lib = new LibraryEntity();
        lib.setName(name);
        lib.setType("MANGA");
        lib.setGroupingMode("AUTO_SERIES");
        lib.setDefaultStorageType("LOCAL");
        lib.setWatchPath(watchPath);
        return libraryRepository.save(lib);
    }

    private LibraryFolderEntity createLibraryFolder(long libraryId, String path) {
        LibraryFolderEntity folder = new LibraryFolderEntity();
        folder.setLibraryId(libraryId);
        folder.setPath(path);
        return libraryFolderRepository.save(folder);
    }

    private IngestJobEntity createIngestJob(long libraryId, String filename, String createdAt) {
        IngestJobEntity job = new IngestJobEntity();
        job.setLibraryId(libraryId);
        job.setSourcePath("/watch/ingest/" + filename);
        job.setOriginalFilename(filename);
        job.setStatus("DONE");
        job.setCreatedAt(createdAt);
        return ingestJobRepository.save(job);
    }

    private List<Long> extractIds(MvcResult result) throws Exception {
        JsonNode root = objectMapper.readTree(result.getResponse().getContentAsString());
        List<Long> ids = new ArrayList<>();
        for (JsonNode node : root) {
            ids.add(node.get("id").asLong());
        }
        return ids;
    }

    private static Cookie extractCookieByName(MvcResult result, String name) {
        Cookie cookie = result.getResponse().getCookie(name);
        if (cookie != null) {
            return cookie;
        }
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
