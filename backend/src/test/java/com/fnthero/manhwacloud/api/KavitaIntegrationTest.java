package com.fnthero.manhwacloud.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fnthero.manhwacloud.config.DataDirectoryInitializer;
import com.fnthero.manhwacloud.domain.ChapterRepository;
import com.fnthero.manhwacloud.domain.LibraryEntity;
import com.fnthero.manhwacloud.domain.LibraryRepository;
import com.fnthero.manhwacloud.domain.SeriesRepository;
import com.fnthero.manhwacloud.domain.VolumeRepository;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Base64;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import javax.imageio.ImageIO;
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

@SpringBootTest(properties = {"manhwa.kavita.api-key=test-integration-key", "manhwa.ingest.initial-delay-ms=3600000"})
@AutoConfigureMockMvc
@ActiveProfiles("test")
class KavitaIntegrationTest {

    private static final String KEY_HEADER = "x-api-key";
    private static final String KEY = "test-integration-key";

    @TempDir
    static Path data;

    @DynamicPropertySource
    static void dataDir(DynamicPropertyRegistry registry) {
        DataDirectoryInitializer.ensureDirectories(data);
        registry.add("manhwa.data-dir", data::toString);
    }

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired LibraryRepository libraries;
    @Autowired SeriesRepository series;
    @Autowired VolumeRepository volumes;
    @Autowired ChapterRepository chapters;

    @Test
    void registersAndLocksCoversUsingDownloaderPayloads() throws Exception {
        Path watch = Files.createDirectories(data.resolve("watch/webtoon"));
        Path folder = Files.createDirectory(watch.resolve("연결 테스트"));
        Path neighbour = Files.createDirectory(watch.resolve("다른 작품"));
        LibraryEntity library = new LibraryEntity();
        library.setName("웹툰");
        library.setType("WEBTOON");
        library.setWatchPath(watch.toString());
        long libraryId = libraries.save(library).getId();
        byte[] cover = jpeg(0xff8800);
        createZip(folder.resolve("연결 테스트 c0001 - 첫 장.zip"), cover);
        createZip(neighbour.resolve("다른 작품 c0001.zip"), cover);

        mvc.perform(get("/api/Server/server-info").header(KEY_HEADER, KEY)).andExpect(status().isOk());
        mvc.perform(get("/api/Library/libraries").header(KEY_HEADER, KEY))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].folders[0]").value(watch.toString()));
        mvc.perform(post("/api/Library/scan-folder").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(Map.of("apiKey", KEY, "folderPath", folder.toString(),
                                "abortOnNoSeriesMatch", false))))
                .andExpect(status().isOk());
        awaitChapterCount(libraryId, 1);
        var entry = series.findByLibraryIdOrderBySortTitleAsc(libraryId).getFirst();
        var chapter = chapters.findBySeriesIdOrderByChapterNumberAsc(entry.getId()).getFirst();
        long volumeId = chapter.getVolumeId();
        mvc.perform(get("/api/Search/search").header(KEY_HEADER, KEY).param("queryString", "연결테스트"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.series[0].seriesId").value(entry.getId()));

        upload("series", entry.getId(), cover);
        upload("volume", volumeId, cover);
        String volumeCover = volumes.findById(volumeId).orElseThrow().getCoverPath();
        upload("chapter", chapter.getId(), jpeg(0x0044dd));

        mvc.perform(post("/api/Chapter/update").header(KEY_HEADER, KEY).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(Map.of("id", chapter.getId(), "titleName", "첫 번째 회차",
                                "titleNameLocked", true, "sortOrder", 1.0, "sortOrderLocked", true))))
                .andExpect(status().isOk());
        mvc.perform(get("/api/Series/volumes").header(KEY_HEADER, KEY).param("seriesId", entry.getId().toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].coverImage").value(volumeCover))
                .andExpect(jsonPath("$[0].chapters[0].coverImageLocked").value(true))
                .andExpect(jsonPath("$[0].chapters[0].titleName").value("첫 번째 회차"))
                .andExpect(jsonPath("$[0].chapters[0].titleNameLocked").value(true))
                .andExpect(jsonPath("$[0].chapters[0].sortOrderLocked").value(true))
                .andExpect(jsonPath("$[0].chapters[0].files[0].fileName").value("연결 테스트 c0001 - 첫 장.zip"));
        var savedSeries = series.findById(entry.getId()).orElseThrow();
        assertThat(savedSeries.isCoverLocked()).isTrue();
        assertThat(data.resolve("thumbnails").resolve(savedSeries.getCoverPath())).isRegularFile();

        createZip(folder.resolve("연결 테스트 c0002.zip"), jpeg(0x66aa33));
        mvc.perform(post("/api/Series/scan").header(KEY_HEADER, KEY).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(Map.of("seriesId", entry.getId(), "forceUpdate", false))))
                .andExpect(status().isOk());
        awaitChapterCount(libraryId, 2);
        assertThat(series.findByLibraryIdOrderBySortTitleAsc(libraryId)).hasSize(1);
        assertThat(series.findById(entry.getId()).orElseThrow().getCoverPath()).isEqualTo(savedSeries.getCoverPath());

        mvc.perform(post("/api/Library/scan").header(KEY_HEADER, KEY)
                        .param("libraryId", Long.toString(libraryId)).param("force", "false"))
                .andExpect(status().isOk());
    }

    @Test
    void restrictsCredentialsAndRejectsInvalidCoverData() throws Exception {
        mvc.perform(get("/api/Server/server-info").header(KEY_HEADER, "invalid"))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/libraries").header(KEY_HEADER, KEY)).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/Library/scan-folder").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"apiKey\":\"invalid\",\"folderPath\":\"/unused\"}"))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/api/Upload/series").header(KEY_HEADER, KEY).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":1,\"url\":\"bm90IGFuIGltYWdl\",\"fileName\":\"\",\"lockCover\":true}"))
                .andExpect(status().isBadRequest());
    }

    private void upload(String target, long id, byte[] image) throws Exception {
        mvc.perform(post("/api/Upload/" + target).header(KEY_HEADER, KEY).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(Map.of("id", id, "url", Base64.getEncoder().encodeToString(image),
                                "fileName", "", "lockCover", true))))
                .andExpect(status().isOk());
    }

    private void awaitChapterCount(long libraryId, int count) throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(8).toNanos();
        while (chapters.findByLibraryIdOrderByIdAsc(libraryId).size() < count && System.nanoTime() < deadline) {
            Thread.sleep(50);
        }
        assertThat(chapters.findByLibraryIdOrderByIdAsc(libraryId)).hasSize(count);
    }

    private static byte[] jpeg(int color) throws Exception {
        var image = new BufferedImage(32, 44, BufferedImage.TYPE_INT_RGB);
        image.setRGB(5, 5, color);
        var output = new ByteArrayOutputStream();
        ImageIO.write(image, "jpeg", output);
        return output.toByteArray();
    }

    private static void createZip(Path path, byte[] image) throws Exception {
        try (var zip = new ZipOutputStream(Files.newOutputStream(path))) {
            zip.putNextEntry(new ZipEntry("01.jpg"));
            zip.write(image);
        }
    }
}
