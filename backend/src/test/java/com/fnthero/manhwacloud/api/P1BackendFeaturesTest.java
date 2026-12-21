package com.fnthero.manhwacloud.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fnthero.manhwacloud.config.AppProperties;
import com.fnthero.manhwacloud.config.DataDirectoryInitializer;
import com.fnthero.manhwacloud.domain.ChapterEntity;
import com.fnthero.manhwacloud.domain.ChapterRepository;
import com.fnthero.manhwacloud.domain.CollectionEntity;
import com.fnthero.manhwacloud.domain.CollectionRepository;
import com.fnthero.manhwacloud.domain.IngestJobEntity;
import com.fnthero.manhwacloud.domain.IngestJobRepository;
import com.fnthero.manhwacloud.domain.LibraryEntity;
import com.fnthero.manhwacloud.domain.LibraryFolderEntity;
import com.fnthero.manhwacloud.domain.LibraryFolderRepository;
import com.fnthero.manhwacloud.domain.LibraryRepository;
import com.fnthero.manhwacloud.domain.ReaderSettingEntity;
import com.fnthero.manhwacloud.domain.ReaderSettingRepository;
import com.fnthero.manhwacloud.domain.SeriesEntity;
import com.fnthero.manhwacloud.domain.SeriesRepository;
import com.fnthero.manhwacloud.domain.UserEntity;
import com.fnthero.manhwacloud.domain.UserRepository;
import com.fnthero.manhwacloud.domain.VolumeEntity;
import com.fnthero.manhwacloud.domain.VolumeRepository;
import com.fnthero.manhwacloud.ingest.IngestWorkerService;
import com.fnthero.manhwacloud.metadata.FilenameSeriesParser;
import com.fnthero.manhwacloud.metadata.ParsedFilename;
import com.fnthero.manhwacloud.security.JwtTokenService;
import jakarta.servlet.http.Cookie;
import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

@SpringBootTest(properties = {
        "manhwa.ingest.initial-delay-ms=3600000"
})
@AutoConfigureMockMvc
@ActiveProfiles("test")
class P1BackendFeaturesTest {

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
    private AppProperties appProperties;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private LibraryRepository libraryRepository;

    @Autowired
    private LibraryFolderRepository libraryFolderRepository;

    @Autowired
    private SeriesRepository seriesRepository;

    @Autowired
    private VolumeRepository volumeRepository;

    @Autowired
    private ChapterRepository chapterRepository;

    @Autowired
    private CollectionRepository collectionRepository;

    @Autowired
    private IngestJobRepository ingestJobRepository;

    @Autowired
    private ReaderSettingRepository readerSettingRepository;

    @Autowired
    private IngestWorkerService ingestWorkerService;

    private Cookie adminCookie;
    private Cookie userCookie;
    private UserEntity userEntity;

    @BeforeEach
    void setUp() throws Exception {
        readerSettingRepository.deleteAll();
        collectionRepository.deleteAll();
        ingestJobRepository.deleteAll();
        chapterRepository.deleteAll();
        volumeRepository.deleteAll();
        seriesRepository.deleteAll();
        libraryFolderRepository.deleteAll();
        libraryRepository.deleteAll();

        mockMvc.perform(post("/api/auth/setup")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"p1admin\",\"password\":\"supersecret123\"}"));

        adminCookie = loginCookie("p1admin", "supersecret123");

        userEntity = userRepository.findByUsername("p1user").orElseGet(() -> {
            UserEntity u = new UserEntity();
            u.setUsername("p1user");
            u.setPasswordHash(passwordEncoder.encode("usersecret123"));
            u.setRole("USER");
            u.setMaxAgeRating("ADULT");
            return userRepository.save(u);
        });
        userCookie = loginCookie("p1user", "usersecret123");
    }

    @Test
    void collectionUpdateSupportsOwnerValidationErrorsAndConflict() throws Exception {
        MvcResult createRes = mockMvc.perform(post("/api/collections")
                        .with(csrf())
                        .cookie(userCookie)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"초기 컬렉션\",\"description\":\"초기 설명\"}"))
                .andExpect(status().isCreated())
                .andReturn();
        long colId = objectMapper.readTree(createRes.getResponse().getContentAsString()).get("id").asLong();

        // Owner updates name & description
        mockMvc.perform(put("/api/collections/{id}", colId)
                        .with(csrf())
                        .cookie(userCookie)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"수정된 컬렉션\",\"description\":\"수정된 설명\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("수정된 컬렉션"))
                .andExpect(jsonPath("$.description").value("수정된 설명"));

        // Blank name -> 400
        mockMvc.perform(put("/api/collections/{id}", colId)
                        .with(csrf())
                        .cookie(userCookie)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"   \",\"description\":\"설명\"}"))
                .andExpect(status().isBadRequest());

        // Missing collection -> 404
        mockMvc.perform(put("/api/collections/{id}", 999999L)
                        .with(csrf())
                        .cookie(userCookie)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"없음\",\"description\":\"설명\"}"))
                .andExpect(status().isNotFound());

        // Non-owner -> 403
        mockMvc.perform(put("/api/collections/{id}", colId)
                        .with(csrf())
                        .cookie(adminCookie)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"가로채기\",\"description\":\"불가\"}"))
                .andExpect(status().isForbidden());

        // Duplicate name -> 409
        CollectionEntity second = new CollectionEntity();
        second.setUserId(userEntity.getId());
        second.setName("중복 이름");
        collectionRepository.save(second);

        mockMvc.perform(put("/api/collections/{id}", colId)
                        .with(csrf())
                        .cookie(userCookie)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"중복 이름\",\"description\":\"충돌\"}"))
                .andExpect(status().isConflict());
    }

    @Test
    void seriesCoverUploadValidatesAdminMimeAndLocksCover() throws Exception {
        LibraryEntity lib = createLibrary("표지 서재", null, "MANGA");
        SeriesEntity series = createSeries(lib.getId(), "표지 테스트");
        byte[] pngBytes = createPngBytes(32, 48, Color.BLUE);

        // Regular user -> 403
        mockMvc.perform(multipart("/api/series/{id}/cover", series.getId())
                        .file(new MockMultipartFile("file", "cover.png", "image/png", pngBytes))
                        .with(csrf())
                        .cookie(userCookie))
                .andExpect(status().isForbidden());

        // Non-image MIME/extension -> 400
        mockMvc.perform(multipart("/api/series/{id}/cover", series.getId())
                        .file(new MockMultipartFile("file", "note.txt", "text/plain", "hello".getBytes(StandardCharsets.UTF_8)))
                        .with(csrf())
                        .cookie(adminCookie))
                .andExpect(status().isBadRequest());

        // Missing series -> 404
        mockMvc.perform(multipart("/api/series/{id}/cover", 999999L)
                        .file(new MockMultipartFile("file", "cover.png", "image/png", pngBytes))
                        .with(csrf())
                        .cookie(adminCookie))
                .andExpect(status().isNotFound());

        // Admin upload -> 200 and coverLocked=true
        mockMvc.perform(multipart("/api/series/{id}/cover", series.getId())
                        .file(new MockMultipartFile("file", "cover.png", "image/png", pngBytes))
                        .with(csrf())
                        .cookie(adminCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.coverLocked").value(true))
                .andExpect(jsonPath("$.coverPath").isNotEmpty());

        SeriesEntity updated = seriesRepository.findById(series.getId()).orElseThrow();
        assertThat(updated.isCoverLocked()).isTrue();
        assertThat(updated.getCoverPath()).isNotBlank();
    }

    @Test
    void comicInfoMangaSetsRtlDefaultOnlyForNewSeriesWithoutOverwritingManualSetting() throws Exception {
        Path watchDir = tempDataDir.resolve("watch-rtl-" + UUID.randomUUID());
        Files.createDirectories(watchDir);
        LibraryEntity lib = createLibrary("RTL 서재", watchDir.toString(), "COMIC");

        String comicInfoRtl = """
                <?xml version="1.0" encoding="utf-8"?>
                <ComicInfo>
                    <Series>RTL만화</Series>
                    <Number>1</Number>
                    <Manga>YesAndRightToLeft</Manga>
                </ComicInfo>
                """;
        Path ch1 = watchDir.resolve("RTL만화 01화.cbz");
        writeCbz(ch1, comicInfoRtl);
        ingestWorkerService.ingestFile(lib.getId(), ch1);

        SeriesEntity created = seriesRepository.findAll().stream()
                .filter(s -> "RTL만화".equals(s.getTitle()))
                .findFirst()
                .orElseThrow();
        ReaderSettingEntity rtlSetting = readerSettingRepository
                .findByScopeTypeAndScopeIdAndUserIdAndDeviceKey("SERIES", created.getId(), 0L, "DEFAULT")
                .orElseThrow();
        assertThat(rtlSetting.getReadDirection()).isEqualTo("RTL");

        // Manual override to LTR must not be overwritten by ingesting chapter 2
        rtlSetting.setReadDirection("LTR");
        readerSettingRepository.save(rtlSetting);

        String comicInfoCh2 = """
                <?xml version="1.0" encoding="utf-8"?>
                <ComicInfo>
                    <Series>RTL만화</Series>
                    <Number>2</Number>
                    <Manga>Yes</Manga>
                </ComicInfo>
                """;
        Path ch2 = watchDir.resolve("RTL만화 02화.cbz");
        writeCbz(ch2, comicInfoCh2);
        ingestWorkerService.ingestFile(lib.getId(), ch2);

        ReaderSettingEntity afterSecond = readerSettingRepository
                .findByScopeTypeAndScopeIdAndUserIdAndDeviceKey("SERIES", created.getId(), 0L, "DEFAULT")
                .orElseThrow();
        assertThat(afterSecond.getReadDirection()).isEqualTo("LTR");
    }

    @Test
    void duplicatesEndpointGroupsMatchingChecksumsAndEnforcesAdminRole() throws Exception {
        LibraryEntity lib1 = createLibrary("서재1", null, "MANGA");
        LibraryEntity lib2 = createLibrary("서재2", null, "MANGA");
        SeriesEntity s1 = createSeries(lib1.getId(), "작품A");
        SeriesEntity s2 = createSeries(lib2.getId(), "작품B");
        VolumeEntity v1 = createVolume(s1.getId(), 1.0);
        VolumeEntity v2 = createVolume(s2.getId(), 1.0);

        createChapter(lib1.getId(), s1.getId(), v1.getId(), "1화", "dup.cbz", "CBZ", "LOCAL", "a.cbz", "checksum-dup-1");
        createChapter(lib2.getId(), s2.getId(), v2.getId(), "1화 복사", "dup-copy.cbz", "CBZ", "LOCAL", "b.cbz", "checksum-dup-1");
        createChapter(lib1.getId(), s1.getId(), v1.getId(), "2화", "unique.cbz", "CBZ", "LOCAL", "c.cbz", "checksum-unique");

        // Regular user -> 403
        mockMvc.perform(get("/api/admin/duplicates").cookie(userCookie))
                .andExpect(status().isForbidden());

        // Admin -> 200 with 1 duplicate group of count 2
        mockMvc.perform(get("/api/admin/duplicates").cookie(adminCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.groups", hasSize(1)))
                .andExpect(jsonPath("$.groups[0].checksum").value("checksum-dup-1"))
                .andExpect(jsonPath("$.groups[0].count").value(2))
                .andExpect(jsonPath("$.groups[0].chapters", hasSize(2)));
    }

    @Test
    void retryFailedIngestJobValidatesStateMissingSourceAndReingests() throws Exception {
        Path watchDir = tempDataDir.resolve("watch-retry-" + UUID.randomUUID());
        Files.createDirectories(watchDir);
        LibraryEntity lib = createLibrary("재시도 서재", watchDir.toString(), "MANGA");

        IngestJobEntity doneJob = createIngestJob(lib.getId(), watchDir.resolve("done.cbz").toString(), "DONE");
        IngestJobEntity missingSourceJob = createIngestJob(lib.getId(), watchDir.resolve("missing.cbz").toString(), "FAILED");

        Path validFile = watchDir.resolve("retry-ok 01화.cbz");
        writeCbz(validFile, null);
        IngestJobEntity retryableJob = createIngestJob(lib.getId(), validFile.toString(), "FAILED");

        // Regular user -> 403
        mockMvc.perform(post("/api/admin/ingest/jobs/{id}/retry", retryableJob.getId())
                        .with(csrf())
                        .cookie(userCookie))
                .andExpect(status().isForbidden());

        // Missing job -> 404
        mockMvc.perform(post("/api/admin/ingest/jobs/{id}/retry", 999999L)
                        .with(csrf())
                        .cookie(adminCookie))
                .andExpect(status().isNotFound());

        // Non-FAILED job -> 400
        mockMvc.perform(post("/api/admin/ingest/jobs/{id}/retry", doneJob.getId())
                        .with(csrf())
                        .cookie(adminCookie))
                .andExpect(status().isBadRequest());

        // Source missing -> 404
        mockMvc.perform(post("/api/admin/ingest/jobs/{id}/retry", missingSourceJob.getId())
                        .with(csrf())
                        .cookie(adminCookie))
                .andExpect(status().isNotFound());

        // Valid FAILED job -> 200 DONE
        mockMvc.perform(post("/api/admin/ingest/jobs/{id}/retry", retryableJob.getId())
                        .with(csrf())
                        .cookie(adminCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DONE"));
    }

    @Test
    void repairExtensionDetectsZipMagicBytesAndRejectsNonLocalStorage() throws Exception {
        LibraryEntity lib = createLibrary("보정 서재", null, "MANGA");
        SeriesEntity series = createSeries(lib.getId(), "보정 작품");
        VolumeEntity volume = createVolume(series.getId(), 1.0);

        String relWrongName = "lib-" + lib.getId() + "/wrong-ext-" + UUID.randomUUID() + ".cbr";
        Path diskFile = appProperties.localStorageDir().resolve(relWrongName);
        Files.createDirectories(diskFile.getParent());
        writeCbz(diskFile, null);

        ChapterEntity localChapter = createChapter(
                lib.getId(), series.getId(), volume.getId(), "오표기 회차",
                "wrong-ext.cbr", "CBR", "LOCAL", relWrongName, "checksum-repair-local"
        );
        ChapterEntity gdriveChapter = createChapter(
                lib.getId(), series.getId(), volume.getId(), "클라우드 회차",
                "cloud.cbr", "CBR", "GDRIVE_ENC", null, "checksum-repair-cloud"
        );

        // Regular user -> 403
        mockMvc.perform(post("/api/admin/chapters/{id}/repair-extension", localChapter.getId())
                        .with(csrf())
                        .cookie(userCookie))
                .andExpect(status().isForbidden());

        // Non-LOCAL -> 400
        mockMvc.perform(post("/api/admin/chapters/{id}/repair-extension", gdriveChapter.getId())
                        .with(csrf())
                        .cookie(adminCookie))
                .andExpect(status().isBadRequest());

        // LOCAL ZIP disguised as .cbr -> repaired to CBZ/.cbz
        MvcResult repairRes = mockMvc.perform(post("/api/admin/chapters/{id}/repair-extension", localChapter.getId())
                        .with(csrf())
                        .cookie(adminCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.changed").value(true))
                .andExpect(jsonPath("$.fileFormat").value("CBZ"))
                .andExpect(jsonPath("$.filename").value("wrong-ext.cbz"))
                .andReturn();

        JsonNode json = objectMapper.readTree(repairRes.getResponse().getContentAsString());
        assertThat(json.get("changed").asBoolean()).isTrue();

        ChapterEntity refreshed = chapterRepository.findById(localChapter.getId()).orElseThrow();
        assertThat(refreshed.getFileFormat()).isEqualTo("CBZ");
        assertThat(refreshed.getOriginalFilename()).isEqualTo("wrong-ext.cbz");
        assertThat(refreshed.getLocalPath()).endsWith(".cbz");
        assertThat(Files.exists(appProperties.localStorageDir().resolve(refreshed.getLocalPath()))).isTrue();
        assertThat(Files.exists(diskFile)).isFalse();

        // Second call -> idempotent changed=false
        mockMvc.perform(post("/api/admin/chapters/{id}/repair-extension", localChapter.getId())
                        .with(csrf())
                        .cookie(adminCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.changed").value(false))
                .andExpect(jsonPath("$.fileFormat").value("CBZ"));
    }

    @Test
    void filenameSeriesParserNoLongerStripsPdfOrEpubExtensions() {
        FilenameSeriesParser parser = new FilenameSeriesParser();
        ParsedFilename pdf = parser.parse("book.pdf");
        ParsedFilename epub = parser.parse("novel.epub");
        ParsedFilename cbz = parser.parse("comic.cbz");

        assertThat(pdf.seriesTitle()).isEqualTo("book.pdf");
        assertThat(epub.seriesTitle()).isEqualTo("novel.epub");
        assertThat(cbz.seriesTitle()).isEqualTo("comic");
    }

    private Cookie loginCookie(String username, String password) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}"))
                .andExpect(status().isOk())
                .andReturn();
        Cookie cookie = result.getResponse().getCookie(JwtTokenService.AUTH_COOKIE_NAME);
        assertThat(cookie).isNotNull();
        return cookie;
    }

    private LibraryEntity createLibrary(String name, String watchPath, String type) {
        LibraryEntity lib = new LibraryEntity();
        lib.setName(name);
        lib.setType(type);
        lib.setWatchPath(watchPath);
        lib.setDefaultStorageType("LOCAL");
        lib.setGroupingMode("AUTO_SERIES");
        LibraryEntity saved = libraryRepository.save(lib);
        if (watchPath != null && !watchPath.isBlank()) {
            LibraryFolderEntity folder = new LibraryFolderEntity();
            folder.setLibraryId(saved.getId());
            folder.setPath(watchPath);
            libraryFolderRepository.save(folder);
        }
        return saved;
    }

    private SeriesEntity createSeries(long libraryId, String title) {
        SeriesEntity s = new SeriesEntity();
        s.setLibraryId(libraryId);
        s.setTitle(title);
        s.setSortTitle(title.toLowerCase());
        return seriesRepository.save(s);
    }

    private VolumeEntity createVolume(long seriesId, double volumeNumber) {
        VolumeEntity v = new VolumeEntity();
        v.setSeriesId(seriesId);
        v.setVolumeNumber(volumeNumber);
        v.setName("1권");
        return volumeRepository.save(v);
    }

    private ChapterEntity createChapter(
            long libraryId, long seriesId, long volumeId, String title,
            String originalFilename, String fileFormat, String storageType,
            String localPath, String checksum
    ) {
        ChapterEntity c = new ChapterEntity();
        c.setLibraryId(libraryId);
        c.setSeriesId(seriesId);
        c.setVolumeId(volumeId);
        c.setChapterNumber(1.0);
        c.setTitle(title);
        c.setOriginalFilename(originalFilename);
        c.setFileFormat(fileFormat);
        c.setStorageType(storageType);
        c.setLocalPath(localPath);
        c.setOriginalChecksum(checksum);
        return chapterRepository.save(c);
    }

    private IngestJobEntity createIngestJob(long libraryId, String sourcePath, String status) {
        IngestJobEntity job = new IngestJobEntity();
        job.setLibraryId(libraryId);
        job.setSourcePath(sourcePath);
        job.setOriginalFilename(Path.of(sourcePath).getFileName().toString());
        job.setStatus(status);
        return ingestJobRepository.save(job);
    }

    private static byte[] createPngBytes(int width, int height, Color color) throws IOException {
        BufferedImage img = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                img.setRGB(x, y, color.getRGB());
            }
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(img, "png", out);
        return out.toByteArray();
    }

    private static void writeCbz(Path path, String comicInfoXml) throws IOException {
        byte[] page = createPngBytes(16, 24, Color.DARK_GRAY);
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(path))) {
            ZipEntry imgEntry = new ZipEntry("001.png");
            zos.putNextEntry(imgEntry);
            zos.write(page);
            zos.closeEntry();
            if (comicInfoXml != null) {
                ZipEntry xmlEntry = new ZipEntry("ComicInfo.xml");
                zos.putNextEntry(xmlEntry);
                zos.write(comicInfoXml.getBytes(StandardCharsets.UTF_8));
                zos.closeEntry();
            }
        }
    }
}
