package com.fnthero.manhwacloud.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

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
import com.fnthero.manhwacloud.domain.VolumeEntity;
import com.fnthero.manhwacloud.domain.VolumeRepository;
import com.fnthero.manhwacloud.security.AuthController;
import com.fnthero.manhwacloud.domain.UserRepository;
import com.fnthero.manhwacloud.security.JwtTokenService;
import jakarta.servlet.http.Cookie;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class OpdsV2AndPseTest {

    @Autowired
    private JwtTokenService tokens;
    @Autowired
    private UserRepository users;

    @TempDir
    static Path tempDataDir;

    @DynamicPropertySource
    static void registerProperties(DynamicPropertyRegistry registry) {
        DataDirectoryInitializer.ensureDirectories(tempDataDir);
        registry.add("manhwa.data-dir", () -> tempDataDir.toAbsolutePath().toString());
    }

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private LibraryRepository libraries;

    @Autowired
    private SeriesRepository series;

    @Autowired
    private VolumeRepository volumes;

    @Autowired
    private ChapterRepository chapters;

    @Autowired
    private ChapterPageRepository chapterPages;

    @Autowired
    private ReadingProgressRepository readingProgress;

    private String fullKey;
    private long fullUserId;
    private String noStreamKey;
    private String noOpdsKey;
    private String teenKey;

    private long libraryId;
    private long publicSeriesId;
    private long adultSeriesId;
    private long publicChapterId;
    private long adultChapterId;
    private byte[] page1Bytes;
    private byte[] page2Bytes;

    @BeforeEach
    void setUp() throws Exception {
        String suffix = Long.toString(System.nanoTime());
        fullKey = key('A', suffix);
        noStreamKey = key('B', suffix);
        noOpdsKey = key('C', suffix);
        teenKey = key('D', suffix);

        fullUserId = insertUser("opds-full-" + suffix, fullKey, "ADULT", "OPDS_ACCESS", "PAGE_STREAMING", "FILE_DOWNLOAD");
        insertUser("opds-nostream-" + suffix, noStreamKey, "ADULT", "OPDS_ACCESS", "FILE_DOWNLOAD");
        insertUser("opds-noopds-" + suffix, noOpdsKey, "ADULT", "PAGE_STREAMING");
        insertUser("opds-teen-" + suffix, teenKey, "TEEN", "OPDS_ACCESS", "PAGE_STREAMING", "FILE_DOWNLOAD");

        LibraryEntity library = new LibraryEntity();
        library.setName("OPDS Test Library " + suffix);
        library.setDefaultStorageType("LOCAL");
        libraryId = libraries.save(library).getId();

        SeriesEntity pubSeries = new SeriesEntity();
        pubSeries.setLibraryId(libraryId);
        pubSeries.setTitle("Public Comic");
        pubSeries.setSortTitle("Public Comic");
        pubSeries.setAgeRating("EVERYONE");
        pubSeries.setAuthor("Alice");
        publicSeriesId = series.save(pubSeries).getId();

        SeriesEntity adSeries = new SeriesEntity();
        adSeries.setLibraryId(libraryId);
        adSeries.setTitle("Adult Comic");
        adSeries.setSortTitle("Adult Comic");
        adSeries.setAgeRating("ADULT");
        adultSeriesId = series.save(adSeries).getId();

        page1Bytes = pngBytes(0xFF0000);
        page2Bytes = pngBytes(0x00FF00);

        Path cbz1 = tempDataDir.resolve("pub-" + suffix + ".cbz");
        writeZip(cbz1, page1Bytes, page2Bytes);
        publicChapterId = createChapter(publicSeriesId, "Chapter 1", cbz1, 2, "pub-" + suffix + ".cbz");

        Path cbz2 = tempDataDir.resolve("adult-" + suffix + ".cbz");
        writeZip(cbz2, page1Bytes, page2Bytes);
        adultChapterId = createChapter(adultSeriesId, "Adult Ch 1", cbz2, 2, "adult-" + suffix + ".cbz");

        ReadingProgressEntity progress = new ReadingProgressEntity();
        progress.setId(new ReadingProgressId(fullUserId, publicChapterId));
        progress.setCurrentPage(1);
        progress.setTotalPages(2);
        progress.setLastReadAt(Instant.parse("2026-12-20T12:00:00Z").toString());
        readingProgress.save(progress);
    }

    @Test
    void headerCatalogHasKeylessLinksAndAuthenticatesEveryResource() throws Exception {
        mvc.perform(get("/opds")).andExpect(status().isUnauthorized())
                .andExpect(header().string("WWW-Authenticate", containsString("Basic")));
        mvc.perform(get("/opds/v2").header("X-API-Key", noOpdsKey)).andExpect(status().isForbidden());
        mvc.perform(get("/opds").header("X-API-Key", fullKey))
                .andExpect(status().isOk()).andExpect(content().string(containsString("/opds/libraries/")));
        mvc.perform(get("/opds/v2").header("Authorization", "Bearer " + fullKey))
                .andExpect(status().isOk()).andExpect(jsonPath("$.navigation[0].href").value("/opds/v2/all"));
        String basic = java.util.Base64.getEncoder().encodeToString(("reader:" + fullKey)
                .getBytes(java.nio.charset.StandardCharsets.UTF_8));
        mvc.perform(get("/opds/v2/all").header("Authorization", "Basic " + basic))
                .andExpect(status().isOk());
        String chapter = "/opds/chapters/" + publicChapterId;
        for (String root : new String[]{"/opds", "/opds/v2"}) {
            mvc.perform(get(root + "/libraries/" + libraryId).header("X-API-Key", fullKey))
                    .andExpect(status().isOk());
            String feed = mvc.perform(get(root + "/series/" + publicSeriesId).header("X-API-Key", fullKey))
                    .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
            assertThat(feed).contains(chapter + "/pages/{pageNumber}", chapter + "/download")
                    .doesNotContain(fullKey, "/null/");
        }
        mvc.perform(get(chapter + "/pages/1").header("X-API-Key", fullKey))
                .andExpect(status().isOk()).andExpect(content().bytes(page1Bytes));
        mvc.perform(get(chapter + "/pages/1").header("X-API-Key", noStreamKey)).andExpect(status().isForbidden());
        mvc.perform(get(chapter + "/download")).andExpect(status().isUnauthorized());
        byte[] archive = mvc.perform(get(chapter + "/download").header("X-API-Key", fullKey))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        assertThat(archive).isNotEmpty();
        assertThat(users.findById(fullUserId).orElseThrow().getOpdsUrlLastUsed()).isNull();
        mvc.perform(get("/opds/v2/" + fullKey)).andExpect(status().isOk());
        assertThat(users.findById(fullUserId).orElseThrow().getOpdsUrlLastUsed()).isNotBlank();
    }

    @Test
    void opdsV2RootLibraryAndSeriesSchemas() throws Exception {
        mvc.perform(get("/opds/v2/" + fullKey))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith("application/opds+json"))
                .andExpect(jsonPath("$.metadata.title").value("Mungge"))
                .andExpect(jsonPath("$.links[0].rel").value("self"))
                .andExpect(jsonPath("$.navigation[0].href").value("/opds/v2/" + fullKey + "/all"))
                .andExpect(jsonPath("$.navigation[1].href").value("/opds/v2/" + fullKey + "/recent"));

        mvc.perform(get("/opds/v2/" + fullKey + "/libraries/" + libraryId))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith("application/opds+json"))
                .andExpect(jsonPath("$.metadata.numberOfItems").value(2))
                .andExpect(jsonPath("$.navigation").isArray())
                .andExpect(jsonPath("$.publications.length()").value(2));

        mvc.perform(get("/opds/v2/" + fullKey + "/all"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith("application/opds+json"))
                .andExpect(jsonPath("$.publications").isArray());

        mvc.perform(get("/opds/v2/" + fullKey + "/recent"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith("application/opds+json"))
                .andExpect(jsonPath("$.publications").isArray());

        mvc.perform(get("/opds/v2/" + fullKey + "/series/" + publicSeriesId))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith("application/opds+json"))
                .andExpect(jsonPath("$.metadata.title").value("Public Comic"))
                .andExpect(jsonPath("$.metadata.author").value("Alice"))
                .andExpect(jsonPath("$.publications.length()").value(1))
                .andExpect(jsonPath("$.publications[0].metadata.numberOfPages").value(2))
                .andExpect(jsonPath("$.publications[0].links[0].rel").value("http://opds-spec.org/acquisition/open-access"))
                .andExpect(jsonPath("$.publications[0].links[0].href").value("/opds/" + fullKey + "/chapters/" + publicChapterId + "/download"))
                .andExpect(jsonPath("$.publications[0].links[1].rel").value("http://vaemendis.net/opds-pse/stream"))
                .andExpect(jsonPath("$.publications[0].links[1].href").value("/opds/" + fullKey + "/chapters/" + publicChapterId + "/pages/{pageNumber}"))
                .andExpect(jsonPath("$.publications[0].links[1].templated").value(true))
                .andExpect(jsonPath("$.publications[0].links[1].properties.numberOfPages").value(2))
                .andExpect(jsonPath("$.publications[0].links[1].properties.lastRead").value(1))
                .andExpect(jsonPath("$.publications[0].links[1].properties.lastReadDate").value("2026-12-20T12:00:00Z"));
    }

    @Test
    void opdsV1AtomFeedIncludesPseAttributesAndKeepsOpenAccess() throws Exception {
        mvc.perform(get("/opds/" + fullKey + "/series/" + publicSeriesId))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("xmlns:pse=\"http://vaemendis.net/opds-pse/ns\"")))
                .andExpect(content().string(containsString("http://opds-spec.org/acquisition/open-access")))
                .andExpect(content().string(containsString("http://vaemendis.net/opds-pse/stream")))
                .andExpect(content().string(containsString("pse:count=\"2\"")))
                .andExpect(content().string(containsString("pse:lastRead=\"1\"")))
                .andExpect(content().string(containsString("pse:lastReadDate=\"2026-12-20T12:00:00Z\"")));
    }

    @Test
    void psePageStreamingReturnsImagesAndValidatesBounds() throws Exception {
        byte[] streamed1 = mvc.perform(get("/opds/" + fullKey + "/chapters/" + publicChapterId + "/pages/1"))
                .andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.IMAGE_PNG))
                .andReturn()
                .getResponse()
                .getContentAsByteArray();
        assertThat(streamed1).isEqualTo(page1Bytes);

        byte[] streamed2 = mvc.perform(get("/opds/" + fullKey + "/chapters/" + publicChapterId + "/pages/2"))
                .andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.IMAGE_PNG))
                .andReturn()
                .getResponse()
                .getContentAsByteArray();
        assertThat(streamed2).isEqualTo(page2Bytes);

        mvc.perform(get("/opds/" + fullKey + "/chapters/" + publicChapterId + "/pages/0"))
                .andExpect(status().isNotFound());
        mvc.perform(get("/opds/" + fullKey + "/chapters/" + publicChapterId + "/pages/99"))
                .andExpect(status().isNotFound());
    }

    @Test
    void webPagePermissionAndMaskedAccessPaths() throws Exception {
        Cookie auth = new Cookie("MANHWA_AUTH", tokens.createToken(users.findById(fullUserId).orElseThrow()));
        String page = "/api/chapters/" + publicChapterId + "/pages/1";
        String thumbnail = page + "/thumbnail";
        mvc.perform(get(page).cookie(auth)).andExpect(status().isOk()).andExpect(content().bytes(page1Bytes));
        mvc.perform(get(thumbnail).cookie(auth)).andExpect(status().isOk());
        jdbc.update("DELETE FROM user_permissions WHERE user_id = ? AND permission = 'PAGE_STREAMING'", fullUserId);
        mvc.perform(get(page).cookie(auth)).andExpect(status().isForbidden());
        mvc.perform(get(thumbnail).cookie(auth)).andExpect(status().isForbidden());
        for (String base : new String[]{"/opds/", "/opds/v2/"}) {
            var request = mvc.perform(get(base + fullKey + "/libraries/1")).andReturn().getRequest();
            assertThat(request.getAttribute("safeRequestPath")).isEqualTo(base + "***/libraries/1");
        }
    }

    @Test
    void enforcesPermissionsAndInvalidKeys() throws Exception {
        // Missing PAGE_STREAMING -> 403 on PSE page streaming
        mvc.perform(get("/opds/" + noStreamKey + "/chapters/" + publicChapterId + "/pages/1"))
                .andExpect(status().isForbidden());

        // Missing OPDS_ACCESS -> 403 on both v2 and PSE
        mvc.perform(get("/opds/v2/" + noOpdsKey))
                .andExpect(status().isForbidden());
        mvc.perform(get("/opds/" + noOpdsKey + "/chapters/" + publicChapterId + "/pages/1"))
                .andExpect(status().isForbidden());

        // Invalid key -> 401
        String badKey = "Z".repeat(32);
        mvc.perform(get("/opds/v2/" + badKey))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/opds/v2/short-key"))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/opds/" + badKey + "/chapters/" + publicChapterId + "/pages/1"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void filtersAdultContentByAgeRating() throws Exception {
        mvc.perform(get("/opds/v2/" + teenKey + "/libraries/" + libraryId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.metadata.numberOfItems").value(1))
                .andExpect(jsonPath("$.publications[0].metadata.title").value("Public Comic"));

        mvc.perform(get("/opds/v2/" + teenKey + "/series/" + adultSeriesId))
                .andExpect(status().isNotFound());

        mvc.perform(get("/opds/" + teenKey + "/chapters/" + adultChapterId + "/pages/1"))
                .andExpect(status().isNotFound());
    }

    private long insertUser(String username, String rawKey, String maxAgeRating, String... perms) {
        jdbc.update("""
                INSERT INTO users(username, password_hash, role, api_key_hash, max_age_rating, library_access_mode)
                VALUES (?, 'unused', 'USER', ?, ?, 'ALL')
                """, username, AuthController.sha256Hex(rawKey), maxAgeRating);
        long userId = jdbc.queryForObject("SELECT id FROM users WHERE username = ?", Long.class, username);
        for (String perm : perms) {
            jdbc.update("INSERT INTO user_permissions(user_id, permission) VALUES (?, ?)", userId, perm);
        }
        return userId;
    }

    private long createChapter(long seriesId, String title, Path archivePath, int totalPages, String filename) {
        VolumeEntity vol = new VolumeEntity();
        vol.setSeriesId(seriesId);
        vol.setVolumeNumber(1.0);
        vol.setName("Vol 1");
        long volumeId = volumes.save(vol).getId();

        ChapterEntity ch = new ChapterEntity();
        ch.setLibraryId(libraryId);
        ch.setSeriesId(seriesId);
        ch.setVolumeId(volumeId);
        ch.setChapterNumber(1.0);
        ch.setTitle(title);
        ch.setTotalPages(totalPages);
        ch.setFileFormat("CBZ");
        ch.setStorageType("LOCAL");
        ch.setLocalPath(archivePath.toAbsolutePath().toString());
        ch.setOriginalFilename(filename);
        ch.setOriginalChecksum("chk-" + filename);
        long chapterId = chapters.save(ch).getId();

        for (int i = 1; i <= totalPages; i++) {
            ChapterPageEntity page = new ChapterPageEntity();
            page.setChapterId(chapterId);
            page.setPageNumber(i);
            page.setEntryName(String.format("%02d.png", i));
            chapterPages.save(page);
        }
        return chapterId;
    }

    private static String key(char prefix, String suffix) {
        String raw = prefix + suffix;
        return raw.length() >= 32 ? raw.substring(0, 32) : raw + "0".repeat(32 - raw.length());
    }

    private static void writeZip(Path path, byte[] page1, byte[] page2) throws Exception {
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(path))) {
            zos.putNextEntry(new ZipEntry("01.png"));
            zos.write(page1);
            zos.closeEntry();
            zos.putNextEntry(new ZipEntry("02.png"));
            zos.write(page2);
            zos.closeEntry();
        }
    }

    private static byte[] pngBytes(int rgb) throws Exception {
        BufferedImage img = new BufferedImage(4, 4, BufferedImage.TYPE_INT_RGB);
        img.setRGB(0, 0, rgb);
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        ImageIO.write(img, "png", baos);
        return baos.toByteArray();
    }
}
