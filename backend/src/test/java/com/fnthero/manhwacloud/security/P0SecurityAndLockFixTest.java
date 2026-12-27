package com.fnthero.manhwacloud.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fnthero.manhwacloud.archive.ThumbnailGenerator;
import com.fnthero.manhwacloud.config.DataDirectoryInitializer;
import com.fnthero.manhwacloud.domain.ChapterEntity;
import com.fnthero.manhwacloud.domain.ChapterRepository;
import com.fnthero.manhwacloud.domain.LibraryEntity;
import com.fnthero.manhwacloud.domain.LibraryRepository;
import com.fnthero.manhwacloud.domain.ReadingListEntity;
import com.fnthero.manhwacloud.domain.ReadingListItemEntity;
import com.fnthero.manhwacloud.domain.ReadingListItemRepository;
import com.fnthero.manhwacloud.domain.ReadingListRepository;
import com.fnthero.manhwacloud.domain.ReadingProgressRepository;
import com.fnthero.manhwacloud.domain.SeriesEntity;
import com.fnthero.manhwacloud.domain.SeriesRepository;
import com.fnthero.manhwacloud.domain.UserEntity;
import com.fnthero.manhwacloud.domain.UserRepository;
import com.fnthero.manhwacloud.domain.VolumeEntity;
import com.fnthero.manhwacloud.domain.VolumeRepository;
import jakarta.servlet.http.Cookie;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import java.util.zip.CRC32;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

@SpringBootTest(properties = {"manhwa.kavita.api-key=test-p0-key"})
@AutoConfigureMockMvc
@ActiveProfiles("test")
class P0SecurityAndLockFixTest {

    private static final String KAVITA_KEY_HEADER = "x-api-key";
    private static final String KAVITA_KEY = "test-p0-key";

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
    private LibraryRepository libraryRepository;

    @Autowired
    private SeriesRepository seriesRepository;

    @Autowired
    private VolumeRepository volumeRepository;

    @Autowired
    private ChapterRepository chapterRepository;

    @Autowired
    private ReadingProgressRepository progressRepository;

    @Autowired
    private ReadingListRepository readingListRepository;

    @Autowired
    private ReadingListItemRepository readingListItemRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private AuthController authController;

    private Cookie adminAuth;
    private Cookie adminXsrf;
    private Cookie userAuth;
    private Cookie userXsrf;
    private UserEntity normalUser;

    @BeforeEach
    void setUp() throws Exception {
        authController.resetLoginRateLimiter();
        jdbcTemplate.update("DELETE FROM user_library_access");
        readingListItemRepository.deleteAll();
        readingListRepository.deleteAll();
        progressRepository.deleteAll();
        chapterRepository.deleteAll();
        volumeRepository.deleteAll();
        seriesRepository.deleteAll();
        libraryRepository.deleteAll();
        userRepository.findByUsername("p0user").ifPresent(userRepository::delete);

        mockMvc.perform(post("/api/auth/setup")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"p0admin\",\"password\":\"adminpass123\"}"));

        MvcResult adminLogin = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"p0admin\",\"password\":\"adminpass123\"}"))
                .andExpect(status().isOk())
                .andReturn();
        adminAuth = extractCookie(adminLogin, JwtTokenService.AUTH_COOKIE_NAME);
        MvcResult adminMe = mockMvc.perform(get("/api/auth/me").cookie(adminAuth))
                .andExpect(status().isOk())
                .andReturn();
        adminXsrf = extractCookie(adminMe, "XSRF-TOKEN");

        mockMvc.perform(post("/api/admin/users")
                        .cookie(adminAuth, adminXsrf)
                        .header("X-XSRF-TOKEN", adminXsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"p0user\",\"password\":\"userpass123\",\"role\":\"USER\",\"maxAgeRating\":\"TEEN\"}"))
                .andExpect(status().isCreated());
        normalUser = userRepository.findByUsername("p0user").orElseThrow();

        MvcResult userLogin = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"p0user\",\"password\":\"userpass123\"}"))
                .andExpect(status().isOk())
                .andReturn();
        userAuth = extractCookie(userLogin, JwtTokenService.AUTH_COOKIE_NAME);
        MvcResult userMe = mockMvc.perform(get("/api/auth/me").cookie(userAuth))
                .andExpect(status().isOk())
                .andReturn();
        userXsrf = extractCookie(userMe, "XSRF-TOKEN");
    }

    @Test
    void enforcesContentAccessOnProgressReadingListsAndDefaultReaderSettings() throws Exception {
        LibraryEntity allowedLib = createLibrary("Allowed Lib");
        LibraryEntity restrictedLib = createLibrary("Restricted Lib");

        SeriesEntity allowedSeries = createSeries(allowedLib.getId(), "Allowed Series", "TEEN");
        VolumeEntity allowedVol = createVolume(allowedSeries.getId(), 1.0, "Vol 1");
        ChapterEntity allowedCh = createChapter(allowedLib.getId(), allowedSeries.getId(), allowedVol.getId(), 1.0, "Ch 1");

        SeriesEntity adultSeries = createSeries(allowedLib.getId(), "Adult Series", "ADULT");
        VolumeEntity adultVol = createVolume(adultSeries.getId(), 1.0, "Vol 1");
        ChapterEntity adultCh = createChapter(allowedLib.getId(), adultSeries.getId(), adultVol.getId(), 1.0, "Adult Ch 1");

        SeriesEntity restrictedSeries = createSeries(restrictedLib.getId(), "Restricted Series", "EVERYONE");
        VolumeEntity restrictedVol = createVolume(restrictedSeries.getId(), 1.0, "Vol 1");
        ChapterEntity restrictedCh = createChapter(restrictedLib.getId(), restrictedSeries.getId(), restrictedVol.getId(), 1.0, "Restricted Ch 1");

        // Restrict p0user to allowedLib only via the new Admin API
        mockMvc.perform(put("/api/admin/users/{id}/library-access", normalUser.getId())
                        .cookie(adminAuth, adminXsrf)
                        .header("X-XSRF-TOKEN", adminXsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"mode\":\"SELECTED\",\"libraryIds\":[" + allowedLib.getId() + "]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.libraryIds[0]").value(allowedLib.getId()));

        // 1. ReadingProgressController: allowed succeeds, restricted library & adult rating return 403
        mockMvc.perform(post("/api/chapters/{id}/read", allowedCh.getId())
                        .cookie(userAuth, userXsrf)
                        .header("X-XSRF-TOKEN", userXsrf.getValue()))
                .andExpect(status().isOk());

        for (ChapterEntity deniedCh : new ChapterEntity[]{adultCh, restrictedCh}) {
            mockMvc.perform(post("/api/chapters/{id}/read", deniedCh.getId())
                            .cookie(userAuth, userXsrf)
                            .header("X-XSRF-TOKEN", userXsrf.getValue()))
                    .andExpect(status().isForbidden());
            mockMvc.perform(delete("/api/chapters/{id}/read", deniedCh.getId())
                            .cookie(userAuth, userXsrf)
                            .header("X-XSRF-TOKEN", userXsrf.getValue()))
                    .andExpect(status().isForbidden());
            mockMvc.perform(post("/api/chapters/{id}/read-previous", deniedCh.getId())
                            .cookie(userAuth, userXsrf)
                            .header("X-XSRF-TOKEN", userXsrf.getValue()))
                    .andExpect(status().isForbidden());
        }
        mockMvc.perform(post("/api/volumes/{id}/read", restrictedVol.getId())
                        .cookie(userAuth, userXsrf)
                        .header("X-XSRF-TOKEN", userXsrf.getValue()))
                .andExpect(status().isForbidden());
        mockMvc.perform(delete("/api/volumes/{id}/read", adultVol.getId())
                        .cookie(userAuth, userXsrf)
                        .header("X-XSRF-TOKEN", userXsrf.getValue()))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/series/{id}/read", restrictedSeries.getId())
                        .cookie(userAuth, userXsrf)
                        .header("X-XSRF-TOKEN", userXsrf.getValue()))
                .andExpect(status().isForbidden());
        mockMvc.perform(delete("/api/series/{id}/read", adultSeries.getId())
                        .cookie(userAuth, userXsrf)
                        .header("X-XSRF-TOKEN", userXsrf.getValue()))
                .andExpect(status().isForbidden());

        // 2. ReadingListController: addItems blocks inaccessible targets, GET filters inaccessible pre-existing items
        ReadingListEntity list = new ReadingListEntity();
        list.setUserId(normalUser.getId());
        list.setName("P0 Filter List");
        list = readingListRepository.saveAndFlush(list);

        mockMvc.perform(post("/api/reading-lists/{id}/items", list.getId())
                        .cookie(userAuth, userXsrf)
                        .header("X-XSRF-TOKEN", userXsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"chapterIds\":[" + restrictedCh.getId() + "]}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/reading-lists/{id}/items", list.getId())
                        .cookie(userAuth, userXsrf)
                        .header("X-XSRF-TOKEN", userXsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"volumeId\":" + adultVol.getId() + "}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/reading-lists/{id}/items", list.getId())
                        .cookie(userAuth, userXsrf)
                        .header("X-XSRF-TOKEN", userXsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"seriesId\":" + restrictedSeries.getId() + "}"))
                .andExpect(status().isForbidden());

        // Seed allowed + restricted items directly to verify read-time filtering
        ReadingListItemEntity itemAllowed = new ReadingListItemEntity();
        itemAllowed.setReadingListId(list.getId());
        itemAllowed.setChapterId(allowedCh.getId());
        itemAllowed.setSortOrder(0);
        ReadingListItemEntity itemRestricted = new ReadingListItemEntity();
        itemRestricted.setReadingListId(list.getId());
        itemRestricted.setChapterId(restrictedCh.getId());
        itemRestricted.setSortOrder(1);
        readingListItemRepository.saveAndFlush(itemAllowed);
        readingListItemRepository.saveAndFlush(itemRestricted);

        mockMvc.perform(get("/api/reading-lists").cookie(userAuth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].itemCount").value(1));
        mockMvc.perform(get("/api/reading-lists/{id}", list.getId()).cookie(userAuth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.itemCount").value(1))
                .andExpect(jsonPath("$.items", hasSize(1)))
                .andExpect(jsonPath("$.items[0].chapter.id").value(allowedCh.getId()));

        // 3. ReaderSettingsController: deviceKey == DEFAULT validates chapter & series access
        mockMvc.perform(put("/api/reader-settings")
                        .cookie(userAuth, userXsrf)
                        .header("X-XSRF-TOKEN", userXsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"scopeType\":\"CHAPTER\",\"scopeId\":" + restrictedCh.getId()
                                + ",\"deviceKey\":\"DEFAULT\",\"pageSize\":1}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(put("/api/reader-settings")
                        .cookie(userAuth, userXsrf)
                        .header("X-XSRF-TOKEN", userXsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"scopeType\":\"SERIES\",\"scopeId\":" + adultSeries.getId()
                                + ",\"readDirection\":\"RTL\"}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(delete("/api/reader-settings")
                        .param("scopeType", "SERIES")
                        .param("scopeId", String.valueOf(restrictedSeries.getId()))
                        .param("deviceKey", "DEFAULT")
                        .cookie(userAuth, userXsrf)
                        .header("X-XSRF-TOKEN", userXsrf.getValue()))
                .andExpect(status().isForbidden());

        mockMvc.perform(put("/api/reader-settings")
                        .cookie(userAuth, userXsrf)
                        .header("X-XSRF-TOKEN", userXsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"scopeType\":\"SERIES\",\"scopeId\":" + allowedSeries.getId()
                                + ",\"deviceKey\":\"DEFAULT\",\"readDirection\":\"RTL\"}"))
                .andExpect(status().isNoContent());
        mockMvc.perform(delete("/api/reader-settings")
                        .param("scopeType", "SERIES")
                        .param("scopeId", String.valueOf(allowedSeries.getId()))
                        .param("deviceKey", "DEFAULT")
                        .cookie(userAuth, userXsrf)
                        .header("X-XSRF-TOKEN", userXsrf.getValue()))
                .andExpect(status().isNoContent());
    }

    @Test
    void managesUserLibraryAccessEndpointsAndValidations() throws Exception {
        LibraryEntity lib1 = createLibrary("Lib 1");
        LibraryEntity lib2 = createLibrary("Lib 2");

        mockMvc.perform(get("/api/admin/users/{id}/library-access", normalUser.getId()).cookie(adminAuth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.libraryIds", hasSize(0)));

        mockMvc.perform(put("/api/admin/users/{id}/library-access", normalUser.getId())
                        .cookie(adminAuth, adminXsrf)
                        .header("X-XSRF-TOKEN", adminXsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"mode\":\"SELECTED\",\"libraryIds\":[" + lib2.getId() + "," + lib1.getId() + "," + lib1.getId() + "]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.libraryIds", hasSize(2)))
                .andExpect(jsonPath("$.libraryIds[0]").value(lib1.getId()))
                .andExpect(jsonPath("$.libraryIds[1]").value(lib2.getId()));

        mockMvc.perform(put("/api/admin/users/{id}/library-access", normalUser.getId())
                        .cookie(adminAuth, adminXsrf)
                        .header("X-XSRF-TOKEN", adminXsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"mode\":\"SELECTED\",\"libraryIds\":[999999]}"))
                .andExpect(status().isNotFound());

        mockMvc.perform(get("/api/admin/users/999999/library-access").cookie(adminAuth))
                .andExpect(status().isNotFound());

        mockMvc.perform(put("/api/admin/users/{id}/library-access", normalUser.getId())
                        .cookie(userAuth, userXsrf)
                        .header("X-XSRF-TOKEN", userXsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"mode\":\"SELECTED\",\"libraryIds\":[]}"))
                .andExpect(status().isForbidden());

        mockMvc.perform(put("/api/admin/users/{id}/library-access", normalUser.getId())
                        .cookie(adminAuth, adminXsrf)
                        .header("X-XSRF-TOKEN", adminXsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"mode\":\"SELECTED\",\"libraryIds\":[]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.libraryIds", hasSize(0)));
    }

    @Test
    void changesOwnPasswordWithValidationAndInvalidatesOldToken() throws Exception {
        mockMvc.perform(put("/api/auth/password")
                        .cookie(userXsrf)
                        .header("X-XSRF-TOKEN", userXsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"currentPassword\":\"userpass123\",\"newPassword\":\"newpass123\"}"))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(put("/api/auth/password")
                        .cookie(userAuth, userXsrf)
                        .header("X-XSRF-TOKEN", userXsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"currentPassword\":\"wrongpass\",\"newPassword\":\"newpass123\"}"))
                .andExpect(status().isBadRequest());

        mockMvc.perform(put("/api/auth/password")
                        .cookie(userAuth, userXsrf)
                        .header("X-XSRF-TOKEN", userXsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"currentPassword\":\"userpass123\",\"newPassword\":\"12345\"}"))
                .andExpect(status().isBadRequest());

        Cookie oldAuthCookie = userAuth;
        MvcResult changed = mockMvc.perform(put("/api/auth/password")
                        .cookie(userAuth, userXsrf)
                        .header("X-XSRF-TOKEN", userXsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"currentPassword\":\"userpass123\",\"newPassword\":\"newpass123\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value("Password updated"))
                .andReturn();
        Cookie refreshedCookie = extractCookie(changed, JwtTokenService.AUTH_COOKIE_NAME);
        assertThat(refreshedCookie).isNotNull();

        mockMvc.perform(get("/api/auth/me").cookie(oldAuthCookie))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/auth/me").cookie(refreshedCookie))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"p0user\",\"password\":\"userpass123\"}"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"p0user\",\"password\":\"newpass123\"}"))
                .andExpect(status().isOk());
    }

    @Test
    void respectsKavitaChapterLockFlagsOnUpdate() throws Exception {
        LibraryEntity lib = createLibrary("Kavita Lib");
        SeriesEntity series = createSeries(lib.getId(), "Kavita Series", "EVERYONE");
        VolumeEntity vol = createVolume(series.getId(), 1.0, "Vol 1");
        ChapterEntity chapter = createChapter(lib.getId(), series.getId(), vol.getId(), 1.0, "Original Title");
        chapter.setTitleLocked(true);
        chapter.setSortOrderLocked(true);
        chapter = chapterRepository.saveAndFlush(chapter);

        mockMvc.perform(post("/api/Chapter/update")
                        .header(KAVITA_KEY_HEADER, KAVITA_KEY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":" + chapter.getId()
                                + ",\"titleName\":\"Overwritten Title\",\"sortOrder\":99.0}"))
                .andExpect(status().isOk());

        ChapterEntity lockedAfter = chapterRepository.findById(chapter.getId()).orElseThrow();
        assertThat(lockedAfter.getTitle()).isEqualTo("Original Title");
        assertThat(lockedAfter.getChapterNumber()).isEqualTo(1.0);
        assertThat(lockedAfter.isTitleLocked()).isTrue();
        assertThat(lockedAfter.isSortOrderLocked()).isTrue();

        // Unlock and update in subsequent call
        lockedAfter.setTitleLocked(false);
        lockedAfter.setSortOrderLocked(false);
        chapterRepository.saveAndFlush(lockedAfter);

        mockMvc.perform(post("/api/Chapter/update")
                        .header(KAVITA_KEY_HEADER, KAVITA_KEY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":" + chapter.getId()
                                + ",\"titleName\":\"Updated Title\",\"sortOrder\":5.0}"))
                .andExpect(status().isOk());

        ChapterEntity unlockedAfter = chapterRepository.findById(chapter.getId()).orElseThrow();
        assertThat(unlockedAfter.getTitle()).isEqualTo("Updated Title");
        assertThat(unlockedAfter.getChapterNumber()).isEqualTo(5.0);
    }

    @Test
    void enforcesPixelLimitBeforeExternalCliInThumbnailGenerator() throws Exception {
        Path oversizedPng = tempDataDir.resolve("oversized.png");
        Files.write(oversizedPng, minimalPngHeaderBytes(6000, 5000)); // 30Mpx > 25Mpx

        assertThatThrownBy(() -> ThumbnailGenerator.enforcePixelLimitBeforeCli(oversizedPng, "oversized.png"))
                .isInstanceOf(IOException.class)
                .hasMessageContaining("maximum allowed pixel count");

        Path normalPng = tempDataDir.resolve("normal.png");
        Files.write(normalPng, minimalPngHeaderBytes(800, 1200)); // 0.96Mpx <= 25Mpx
        ThumbnailGenerator.enforcePixelLimitBeforeCli(normalPng, "normal.png");

        Path unparseable = tempDataDir.resolve("unknown.bin");
        Files.write(unparseable, new byte[]{1, 2, 3, 4});
        ThumbnailGenerator.enforcePixelLimitBeforeCli(unparseable, "unknown.bin");
    }

    private static byte[] minimalPngHeaderBytes(int width, int height) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(new byte[]{(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A});

        ByteArrayOutputStream ihdr = new ByteArrayOutputStream();
        DataOutputStream dos = new DataOutputStream(ihdr);
        dos.writeInt(width);
        dos.writeInt(height);
        dos.writeByte(8); // bit depth
        dos.writeByte(2); // color type RGB
        dos.writeByte(0); // compression
        dos.writeByte(0); // filter
        dos.writeByte(0); // interlace
        byte[] ihdrData = ihdr.toByteArray();

        DataOutputStream png = new DataOutputStream(out);
        png.writeInt(ihdrData.length);
        png.writeBytes("IHDR");
        png.write(ihdrData);
        CRC32 crc = new CRC32();
        crc.update("IHDR".getBytes());
        crc.update(ihdrData);
        png.writeInt((int) crc.getValue());

        // IEND chunk
        png.writeInt(0);
        png.writeBytes("IEND");
        CRC32 iendCrc = new CRC32();
        iendCrc.update("IEND".getBytes());
        png.writeInt((int) iendCrc.getValue());
        return out.toByteArray();
    }

    private LibraryEntity createLibrary(String name) {
        LibraryEntity lib = new LibraryEntity();
        lib.setName(name);
        lib.setType("MANGA");
        lib.setGroupingMode("AUTO_SERIES");
        lib.setDefaultStorageType("LOCAL");
        return libraryRepository.save(lib);
    }

    private SeriesEntity createSeries(long libraryId, String title, String ageRating) {
        SeriesEntity series = new SeriesEntity();
        series.setLibraryId(libraryId);
        series.setTitle(title);
        series.setSortTitle(title.toLowerCase());
        series.setAgeRating(ageRating);
        return seriesRepository.save(series);
    }

    private VolumeEntity createVolume(long seriesId, double volumeNumber, String name) {
        VolumeEntity vol = new VolumeEntity();
        vol.setSeriesId(seriesId);
        vol.setVolumeNumber(volumeNumber);
        vol.setName(name);
        return volumeRepository.save(vol);
    }

    private ChapterEntity createChapter(long libraryId, long seriesId, long volumeId, double chapterNumber, String title) {
        ChapterEntity ch = new ChapterEntity();
        ch.setLibraryId(libraryId);
        ch.setSeriesId(seriesId);
        ch.setVolumeId(volumeId);
        ch.setChapterNumber(chapterNumber);
        ch.setTitle(title);
        ch.setTotalPages(20);
        ch.setFileSize(1024L);
        ch.setFileFormat("CBZ");
        ch.setStorageType("LOCAL");
        ch.setOriginalFilename(title + ".cbz");
        ch.setOriginalChecksum(UUID.randomUUID().toString());
        return chapterRepository.save(ch);
    }

    private static Cookie extractCookie(MvcResult result, String name) {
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
