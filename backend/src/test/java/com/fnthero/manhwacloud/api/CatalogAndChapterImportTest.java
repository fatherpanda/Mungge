package com.fnthero.manhwacloud.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fnthero.manhwacloud.config.DataDirectoryInitializer;
import com.fnthero.manhwacloud.domain.ChapterRepository;
import com.fnthero.manhwacloud.domain.LibraryEntity;
import com.fnthero.manhwacloud.domain.LibraryRepository;
import com.fnthero.manhwacloud.domain.OAuthTokenEntity;
import com.fnthero.manhwacloud.gdrive.GoogleDriveClient;
import com.fnthero.manhwacloud.gdrive.GoogleDriveOAuthService;
import com.fnthero.manhwacloud.security.AuthController;
import com.fnthero.manhwacloud.domain.SeriesEntity;
import com.fnthero.manhwacloud.domain.SeriesRepository;
import jakarta.servlet.http.Cookie;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Optional;
import java.util.HashMap;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@ActiveProfiles("test")
@SpringBootTest(properties = "manhwa.ingest.initial-delay-ms=3600000")
@AutoConfigureMockMvc
class CatalogAndChapterImportTest {

    @TempDir static Path data;

    @DynamicPropertySource
    static void dataDirectory(DynamicPropertyRegistry registry) {
        DataDirectoryInitializer.ensureDirectories(data);
        registry.add("manhwa.data-dir", data::toString);
    }

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired LibraryRepository libraries;
    @Autowired SeriesRepository series;
    @Autowired ChapterRepository chapters;
    @Autowired JdbcTemplate jdbc;
    @MockitoBean GoogleDriveClient drive;
    @MockitoBean GoogleDriveOAuthService oauth;
    private Cookie session;
    private Cookie csrf;

    @Test
    void uploadsRegistersDownloadsRelinksAndSafelyReplacesAnExistingChapter() throws Exception {
        var setup = mvc.perform(post("/api/auth/setup").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"imports-admin\",\"password\":\"sample-password\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse();
        session = setup.getCookie("MANHWA_AUTH");
        csrf = mvc.perform(get("/api/auth/me").cookie(session)).andExpect(status().isOk())
                .andReturn().getResponse().getCookie("XSRF-TOKEN");
        LibraryEntity library = new LibraryEntity();
        library.setName("Webtoon & comics");
        library.setType("WEBTOON");
        Path watch = Files.createDirectories(data.resolve("watch/imports"));
        Path watchSeries = Files.createDirectory(watch.resolve("Example"));
        library.setWatchPath(watch.toString());
        long libraryId = libraries.save(library).getId();
        SeriesEntity title = new SeriesEntity();
        title.setLibraryId(libraryId);
        title.setTitle("Example <Series>");
        title.setSortTitle("Example");
        title.setArtist("Jane Artist");
        title.setWebtoonFolderPath(watchSeries.toString());
        long seriesId = series.save(title).getId();
        String imports = "/api/admin/series/" + seriesId + "/chapter-imports";

        mvc.perform(auth(post(imports + "/preview")).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"filenames\":[\"2.zip\",\"7화.zip\",\"12.5화.zip\"]}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].chapterNumber").value(2))
                .andExpect(jsonPath("$[1].chapterNumber").value(7)).andExpect(jsonPath("$[2].chapterNumber").value(12.5));
        byte[] original = archive("01.png", 0xAABBCC);
        String add = stage(imports, "ADD", null, original);
        assertThat(chapters.findBySeriesIdOrderByChapterNumberAsc(seriesId)).isEmpty();
        JsonNode added = commit(add, "Example 02화.zip", false, 200);
        long id = added.path("resultChapterId").asLong();
        assertThat(id).isPositive();
        assertThat(commit(add, "Example 02화.zip", false, 200).path("resultChapterId").asLong()).isEqualTo(id);
        var chapter = chapters.findById(id).orElseThrow();
        Path originalPath = data.resolve("local-storage").resolve(chapter.getLocalPath());
        assertThat(originalPath.getParent().getParent().getFileName().toString()).isEqualTo("series-" + seriesId);
        assertThat(originalPath.getFileName().toString()).isEqualTo("Example 02화.zip");
        Files.write(watchSeries.resolve("02화.zip"), archive("1.png", 0x123456));
        mvc.perform(auth(post("/api/libraries/" + libraryId + "/scan")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.failures.length()").value(1));
        assertThat(chapters.findBySeriesIdOrderByChapterNumberAsc(seriesId)).hasSize(1);
        mvc.perform(get("/api/chapters/{id}/download", id).cookie(session))
                .andExpect(status().isOk()).andExpect(content().bytes(original));

        String key = issueKey();
        String catalog = "/opds/" + key;
        mvc.perform(get(catalog)).andExpect(status().isOk()).andExpect(content().string(containsString("Webtoon &amp; comics")));
        mvc.perform(get(catalog + "/libraries/" + libraryId)).andExpect(status().isOk())
                .andExpect(content().string(containsString("Example &lt;Series&gt;")));
        mvc.perform(get(catalog + "/series/" + seriesId)).andExpect(status().isOk())
                .andExpect(content().string(containsString("acquisition/open-access")));
        mvc.perform(get(catalog + "/chapters/" + id + "/download")).andExpect(status().isOk())
                .andExpect(content().bytes(original));
        verifyDriveDownload(catalog);
        issueKey();
        mvc.perform(get(catalog + "/chapters/" + id + "/download")).andExpect(status().isUnauthorized());

        mvc.perform(auth(put("/api/chapters/" + id + "/progress")).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"currentPage\":1,\"totalPages\":1,\"contentVersion\":1}"))
                .andExpect(status().isOk());
        mvc.perform(auth(post("/api/chapters/" + id + "/bookmarks")).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"pageNumber\":1,\"contentVersion\":1}"))
                .andExpect(status().isOk());
        Files.delete(originalPath);
        String relink = stage(imports, "RELINK", id, original);
        commit(relink, "Incoming.zip", false, 200);
        assertThat(chapters.findById(id).orElseThrow().getContentVersion()).isEqualTo(1);

        String repack = stage(imports, "REPLACE", id, archive("repacked.png", 0xAABBCC));
        commit(repack, "Example 02화.zip", false, 200);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM page_bookmarks WHERE chapter_id=?", Integer.class, id)).isEqualTo(1);

        verifyRecordTransfers(imports, id);
        String replacement = stage(imports, "REPLACE", id, pages(0xAABBCC, 0xAABBCC));
        mvc.perform(get(replacement).cookie(session)).andExpect(jsonPath("$.impact.archivedPositions").value(1))
                .andExpect(jsonPath("$.impact.archivedBookmarks").value(2));
        commit(replacement, "Example 02화.zip", false, 409);
        commit(replacement, "Example 02화.zip", true, 200);
        mvc.perform(get("/api/chapters/" + id).cookie(session)).andExpect(status().isOk())
                .andExpect(jsonPath("$.contentVersion").value(6))
                .andExpect(jsonPath("$.archivedRecordCount").value(3))
                .andExpect(jsonPath("$.progress.isCompleted").value(true))
                .andExpect(jsonPath("$.progress.currentPage").value(0));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM page_bookmarks WHERE chapter_id=?", Integer.class, id)).isZero();
        mvc.perform(auth(put("/api/chapters/" + id + "/progress")).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"currentPage\":1,\"totalPages\":1,\"contentVersion\":2}"))
                .andExpect(status().isConflict());

        assertThat(jdbc.queryForObject("SELECT label FROM archived_reading_records WHERE chapter_id=? AND label IS NOT NULL",
                String.class, id)).isEqualTo("end");

        mvc.perform(auth(put("/api/reader-settings")).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("scopeType", "SERIES", "scopeId", seriesId,
                                "deviceKey", "PHONE", "pageSize", 1, "fitMode", "width"))))
                .andExpect(status().isNoContent());
        mvc.perform(get("/api/reader-settings/resolve").param("chapterId", Long.toString(id))
                        .param("deviceKey", "PHONE").cookie(session)).andExpect(status().isOk())
                .andExpect(jsonPath("$.settings.fitMode").value("width"));
        mvc.perform(get("/api/reader-settings/resolve").param("chapterId", Long.toString(id))
                        .param("deviceKey", "PC").cookie(session)).andExpect(status().isOk())
                .andExpect(jsonPath("$.settings.fitMode").value("screen"));
        mvc.perform(get("/api/series").param("creator", "Jane").cookie(session))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].id").value(seriesId));
        mvc.perform(get("/api/series").param("creator", "Nobody").cookie(session))
                .andExpect(status().isOk()).andExpect(content().json("[]"));

        jdbc.update("UPDATE series SET age_rating='ADULT' WHERE id=?", seriesId);
        String restrictedKey = "B".repeat(32);
        jdbc.update("""
                INSERT INTO users(username,password_hash,role,api_key_hash,max_age_rating,library_access_mode)
                VALUES('opds-restricted','unused','USER',?,'TEEN','ALL')
                """, AuthController.sha256Hex(restrictedKey));
        long restrictedUserId = jdbc.queryForObject(
                "SELECT id FROM users WHERE username='opds-restricted'", Long.class);
        jdbc.update("INSERT INTO user_permissions(user_id, permission) VALUES (?, 'OPDS_ACCESS')", restrictedUserId);
        jdbc.update("INSERT INTO user_permissions(user_id, permission) VALUES (?, 'FILE_DOWNLOAD')", restrictedUserId);
        String restricted = "/opds/" + restrictedKey;
        mvc.perform(get(restricted + "/series/" + seriesId)).andExpect(status().isNotFound());
        mvc.perform(get(restricted + "/chapters/" + id + "/cover")).andExpect(status().isNotFound());
        mvc.perform(get(restricted + "/chapters/" + id + "/download")).andExpect(status().isNotFound());
    }

    private void verifyRecordTransfers(String imports, long id) throws Exception {
        String name = "Example 02화.zip";
        int original = 0xAABBCC;
        String cover = stage(imports, "REPLACE", id, pages(1, original, 2));
        mvc.perform(get(cover).cookie(session)).andExpect(jsonPath("$.impact.movedPositions").value(1))
                .andExpect(jsonPath("$.impact.movedBookmarks").value(1))
                .andExpect(jsonPath("$.impact.archivedBookmarks").value(0));
        commit(cover, name, false, 200);
        assertPage(id, 2);
        jdbc.update("INSERT INTO page_bookmarks(user_id, chapter_id, page_number, label) "
                + "SELECT user_id,chapter_id,3,'end' FROM reading_progress WHERE chapter_id=?", id);
        commit(stage(imports, "REPLACE", id, pages(2, 1, original)), name, false, 200);
        assertThat(jdbc.queryForObject("SELECT page_number FROM page_bookmarks WHERE chapter_id=? AND label='end'",
                Integer.class, id)).isEqualTo(1);
        commit(stage(imports, "REPLACE", id, pages(2, original)), name, false, 200);
        assertThat(jdbc.queryForObject("SELECT page_number FROM page_bookmarks WHERE chapter_id=? AND label IS NULL",
                Integer.class, id)).isEqualTo(2);
    }

    private void assertPage(long id, int expected) {
        assertThat(jdbc.queryForObject("SELECT current_page FROM reading_progress WHERE chapter_id=?", Integer.class, id))
                .isEqualTo(expected);
        assertThat(jdbc.queryForObject("SELECT page_number FROM page_bookmarks WHERE chapter_id=?", Integer.class, id))
                .isEqualTo(expected);
    }

    private static byte[] pages(int... colors) throws Exception {
        var bytes = new ByteArrayOutputStream();
        try (var output = new ZipOutputStream(bytes)) {
            for (int i = 0; i < colors.length; i++) {
                var image = new BufferedImage(10, 20, BufferedImage.TYPE_INT_RGB);
                image.setRGB(2, 3, colors[i]);
                output.putNextEntry(new ZipEntry(i + ".png"));
                ImageIO.write(image, "png", output);
            }
        }
        return bytes.toByteArray();
    }

    private void verifyDriveDownload(String catalog) throws Exception {
        OAuthTokenEntity token = new OAuthTokenEntity();
        token.setRootFolderId("test-root");
        when(oauth.getStoredTokenMetadata()).thenReturn(Optional.of(token));
        when(oauth.getValidAccessToken()).thenReturn("test-access-token");
        when(drive.findOrCreateFolder(anyString(), anyString(), anyString())).thenReturn("test-folder");
        Map<String, byte[]> remote = new HashMap<>();
        when(drive.uploadResumable(anyString(), any(Path.class), anyString(), anyString())).thenAnswer(call -> {
            String objectId = UUID.randomUUID().toString();
            remote.put(objectId, Files.readAllBytes(call.getArgument(1, Path.class)));
            return objectId;
        });
        doAnswer(call -> {
            byte[] encrypted = remote.get(call.getArgument(1, String.class));
            call.getArgument(2, GoogleDriveClient.StreamConsumer.class)
                    .accept(new ByteArrayInputStream(encrypted), encrypted.length);
            return null;
        }).when(drive).downloadStream(anyString(), anyString(), any());

        LibraryEntity cloud = new LibraryEntity();
        cloud.setName("Cloud fixture");
        cloud.setDefaultStorageType("GDRIVE_ENC");
        SeriesEntity title = new SeriesEntity();
        title.setLibraryId(libraries.save(cloud).getId());
        title.setTitle("Cloud comic");
        title.setSortTitle("Cloud comic");
        long seriesId = series.save(title).getId();
        byte[] bytes = archive("01.png", 0xAABB22);
        String add = stage("/api/admin/series/" + seriesId + "/chapter-imports", "ADD", null, bytes);
        long id = commit(add, "Cloud comic 02화.zip", false, 200).path("resultChapterId").asLong();
        var chapter = chapters.findById(id).orElseThrow();
        assertThat(remote.get(chapter.getGdriveFileId())).isNotEqualTo(bytes);
        assertThat(chapter.getLocalPath()).isNull();
        mvc.perform(get(catalog + "/chapters/" + id + "/download")).andExpect(status().isOk())
                .andExpect(content().bytes(bytes));
    }

    private MockHttpServletRequestBuilder auth(MockHttpServletRequestBuilder builder) {
        return builder.cookie(session, csrf).header("X-XSRF-TOKEN", csrf.getValue());
    }

    private String issueKey() throws Exception {
        return json.readTree(mvc.perform(auth(post("/api/auth/opds-key"))).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray()).path("apiKey").asText();
    }

    private String stage(String base, String action, Long chapterId, byte[] bytes) throws Exception {
        String path = base + "/" + UUID.randomUUID();
        var upload = multipart(path).file(new MockMultipartFile("file", "02화.zip", "application/zip", bytes))
                .param("action", action);
        if (chapterId != null) upload.param("chapterId", chapterId.toString());
        mvc.perform(auth(upload)).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("STAGED"));
        mvc.perform(auth(post(path + "/analyze"))).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("READY"));
        return path;
    }

    private JsonNode commit(String path, String filename, boolean reset, int expected) throws Exception {
        return json.readTree(mvc.perform(auth(post(path + "/commit")).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(Map.of("filename", filename, "volumeNumber", 0,
                                "chapterNumber", 2, "confirmPageReset", reset))))
                .andExpect(status().is(expected)).andReturn().getResponse().getContentAsByteArray());
    }

    private static byte[] archive(String name, int color) throws Exception {
        var image = new BufferedImage(10, 20, BufferedImage.TYPE_INT_RGB);
        image.setRGB(2, 3, color);
        var bytes = new ByteArrayOutputStream();
        try (var output = new ZipOutputStream(bytes)) {
            output.putNextEntry(new ZipEntry(name));
            ImageIO.write(image, "png", output);
        }
        return bytes.toByteArray();
    }
}
