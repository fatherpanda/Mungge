package com.fnthero.manhwacloud.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fnthero.manhwacloud.config.AppProperties;
import com.fnthero.manhwacloud.config.DataDirectoryInitializer;
import com.fnthero.manhwacloud.domain.ChapterCoverFileEntity;
import com.fnthero.manhwacloud.domain.ChapterCoverFileRepository;
import com.fnthero.manhwacloud.domain.ChapterEntity;
import com.fnthero.manhwacloud.domain.ChapterRepository;
import com.fnthero.manhwacloud.domain.ChapterThumbnailBundleEntity;
import com.fnthero.manhwacloud.domain.ChapterThumbnailBundleRepository;
import com.fnthero.manhwacloud.domain.LibraryEntity;
import com.fnthero.manhwacloud.domain.LibraryRepository;
import com.fnthero.manhwacloud.domain.SeriesEntity;
import com.fnthero.manhwacloud.domain.SeriesRepository;
import com.fnthero.manhwacloud.domain.UserEntity;
import com.fnthero.manhwacloud.domain.VolumeEntity;
import com.fnthero.manhwacloud.domain.VolumeRepository;
import com.fnthero.manhwacloud.gdrive.GDriveEncryptedStorageProvider;
import com.fnthero.manhwacloud.security.JwtTokenService;
import com.fnthero.manhwacloud.storage.LocalStorageProvider;
import com.fnthero.manhwacloud.storage.StorageLocation;
import com.fnthero.manhwacloud.storage.StorageProviderRegistry;
import com.fnthero.manhwacloud.storage.StorageType;
import jakarta.servlet.http.Cookie;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class P0DeleteAndJwtFollowUpTest {

    @TestConfiguration
    static class StorageProviderStubConfig {

        @Bean
        @Primary
        GDriveEncryptedStorageProvider stubGdriveStorageProvider() {
            GDriveEncryptedStorageProvider mock = Mockito.mock(GDriveEncryptedStorageProvider.class);
            when(mock.supportedType()).thenReturn(StorageType.GDRIVE_ENC);
            return mock;
        }

        @Bean
        @Primary
        StorageProviderRegistry testStorageProviderRegistry(
                LocalStorageProvider localStorageProvider,
                GDriveEncryptedStorageProvider stubGdriveStorageProvider
        ) {
            return new StorageProviderRegistry(List.of(localStorageProvider, stubGdriveStorageProvider));
        }
    }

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
    private GDriveEncryptedStorageProvider gdriveStorageProvider;

    @Autowired
    private AppProperties appProperties;

    @Autowired
    private LibraryRepository libraryRepository;

    @Autowired
    private SeriesRepository seriesRepository;

    @Autowired
    private VolumeRepository volumeRepository;

    @Autowired
    private ChapterRepository chapterRepository;

    @Autowired
    private ChapterCoverFileRepository coverFileRepository;

    @Autowired
    private ChapterThumbnailBundleRepository thumbnailBundleRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private Cookie adminCookie;
    private Cookie adminXsrf;

    @BeforeEach
    void setUp() throws Exception {
        Mockito.reset(gdriveStorageProvider);
        when(gdriveStorageProvider.supportedType()).thenReturn(StorageType.GDRIVE_ENC);

        thumbnailBundleRepository.deleteAll();
        coverFileRepository.deleteAll();
        chapterRepository.deleteAll();
        volumeRepository.deleteAll();
        seriesRepository.deleteAll();
        libraryRepository.deleteAll();

        mockMvc.perform(post("/api/auth/setup")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"p0admin\",\"password\":\"supersecret123\"}"));

        MvcResult loginResult = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"p0admin\",\"password\":\"supersecret123\"}"))
                .andExpect(status().isOk())
                .andReturn();

        adminCookie = loginResult.getResponse().getCookie(JwtTokenService.AUTH_COOKIE_NAME);
        MvcResult meResult = mockMvc.perform(get("/api/auth/me").cookie(adminCookie))
                .andExpect(status().isOk())
                .andReturn();
        adminXsrf = meResult.getResponse().getCookie("XSRF-TOKEN");
        assertThat(adminXsrf).isNotNull();
    }

    @Test
    void deleteSeriesReleasesSqliteConnectionBeforeRemoteDeleteCompletes() throws Exception {
        LibraryEntity library = createLibrary("DeleteNonBlockingLib");
        SeriesEntity targetSeries = createSeries(library.getId(), "Target Series");
        SeriesEntity otherSeries = createSeries(library.getId(), "Other Series");
        VolumeEntity volume = createVolume(targetSeries.getId(), 1.0, "Vol 1");

        Path localArchive = appProperties.cacheDir().resolve("lib-" + library.getId()).resolve("target-ch1.cbz");
        Files.createDirectories(localArchive.getParent());
        Files.writeString(localArchive, "archive-content");

        ChapterEntity chapter = createCloudChapter(
                library.getId(),
                targetSeries.getId(),
                volume.getId(),
                1.0,
                "Target Ch 1",
                localArchive,
                "gdrive-ch-1"
        );

        CountDownLatch remoteDeleteEntered = new CountDownLatch(1);
        CountDownLatch releaseRemoteDelete = new CountDownLatch(1);
        doAnswer(invocation -> {
            remoteDeleteEntered.countDown();
            assertThat(releaseRemoteDelete.await(10, TimeUnit.SECONDS)).isTrue();
            return null;
        }).when(gdriveStorageProvider).delete(any(StorageLocation.class));

        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            Future<Integer> deleteStatusFuture = executor.submit(() -> mockMvc.perform(
                            delete("/api/series/{id}", targetSeries.getId())
                                    .param("deleteRemote", "true")
                                    .cookie(adminCookie, adminXsrf)
                                    .header("X-XSRF-TOKEN", adminXsrf.getValue()))
                    .andReturn()
                    .getResponse()
                    .getStatus());

            assertThat(remoteDeleteEntered.await(5, TimeUnit.SECONDS))
                    .as("Remote delete should start after DB transaction commits")
                    .isTrue();

            // While remote Drive deletion is blocked, a concurrent DB read must succeed without blocking
            // on the single-connection SQLite HikariCP pool.
            mockMvc.perform(get("/api/series").cookie(adminCookie))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$", hasSize(1)))
                    .andExpect(jsonPath("$[0].id").value(otherSeries.getId()))
                    .andExpect(jsonPath("$[0].title").value("Other Series"));

            releaseRemoteDelete.countDown();
            assertThat(deleteStatusFuture.get(5, TimeUnit.SECONDS)).isEqualTo(204);
            assertThat(Files.exists(localArchive)).isFalse();
            assertThat(chapterRepository.findById(chapter.getId())).isEmpty();
        } finally {
            releaseRemoteDelete.countDown();
            executor.shutdownNow();
        }
    }

    @Test
    void deleteSeriesHonorsDeleteRemoteFlagForChapterCoverAndBundle() throws Exception {
        LibraryEntity library = createLibrary("DeleteRemoteFlagLib");

        // Case 1: deleteRemote=false -> local files removed, remote Drive files preserved
        SeriesEntity seriesKeepRemote = createSeries(library.getId(), "Keep Remote Series");
        VolumeEntity vol1 = createVolume(seriesKeepRemote.getId(), 1.0, "Vol 1");
        Path localArchive1 = appProperties.cacheDir().resolve("lib-" + library.getId()).resolve("keep-remote.cbz");
        Files.createDirectories(localArchive1.getParent());
        Files.writeString(localArchive1, "archive-1");
        ChapterEntity ch1 = createCloudChapter(
                library.getId(), seriesKeepRemote.getId(), vol1.getId(), 1.0, "Ch 1", localArchive1, "gdrive-keep-ch");
        Path coverFile1 = createCoverRecord(ch1.getId(), "covers/keep-ch1.cover.jpg", "gdrive-keep-cover");
        thumbnailBundleRepository.save(new ChapterThumbnailBundleEntity(
                ch1.getId(), "gdrive-keep-bundle", "bundle1.enc", "key-1"));

        mockMvc.perform(delete("/api/series/{id}", seriesKeepRemote.getId())
                        .param("deleteRemote", "false")
                        .cookie(adminCookie, adminXsrf)
                        .header("X-XSRF-TOKEN", adminXsrf.getValue()))
                .andExpect(status().isNoContent());

        assertThat(seriesRepository.findById(seriesKeepRemote.getId())).isEmpty();
        assertThat(Files.exists(localArchive1)).isFalse();
        assertThat(Files.exists(coverFile1)).isFalse();
        verify(gdriveStorageProvider, never()).delete(any(StorageLocation.class));

        // Case 2: deleteRemote=true -> local and remote chapter, cover, thumbnail bundle all deleted
        SeriesEntity seriesDeleteRemote = createSeries(library.getId(), "Delete Remote Series");
        VolumeEntity vol2 = createVolume(seriesDeleteRemote.getId(), 1.0, "Vol 1");
        Path localArchive2 = appProperties.cacheDir().resolve("lib-" + library.getId()).resolve("delete-remote.cbz");
        Files.writeString(localArchive2, "archive-2");
        ChapterEntity ch2 = createCloudChapter(
                library.getId(), seriesDeleteRemote.getId(), vol2.getId(), 1.0, "Ch 2", localArchive2, "gdrive-del-ch");
        Path coverFile2 = createCoverRecord(ch2.getId(), "covers/del-ch2.cover.jpg", "gdrive-del-cover");
        thumbnailBundleRepository.save(new ChapterThumbnailBundleEntity(
                ch2.getId(), "gdrive-del-bundle", "bundle2.enc", "key-1"));

        mockMvc.perform(delete("/api/series/{id}", seriesDeleteRemote.getId())
                        .param("deleteRemote", "true")
                        .cookie(adminCookie, adminXsrf)
                        .header("X-XSRF-TOKEN", adminXsrf.getValue()))
                .andExpect(status().isNoContent());

        assertThat(seriesRepository.findById(seriesDeleteRemote.getId())).isEmpty();
        assertThat(Files.exists(localArchive2)).isFalse();
        assertThat(Files.exists(coverFile2)).isFalse();

        ArgumentCaptor<StorageLocation> deletedCaptor = ArgumentCaptor.forClass(StorageLocation.class);
        verify(gdriveStorageProvider, times(3)).delete(deletedCaptor.capture());
        assertThat(deletedCaptor.getAllValues())
                .extracting(StorageLocation::gdriveFileId)
                .containsExactlyInAnyOrder("gdrive-del-ch", "gdrive-del-cover", "gdrive-del-bundle");
    }

    @Test
    void deleteSeriesPreservesLocalAndRemoteFilesWhenDbTransactionRollsBack() throws Exception {
        LibraryEntity library = createLibrary("RollbackLib");
        SeriesEntity series = createSeries(library.getId(), "Rollback Series");
        VolumeEntity volume = createVolume(series.getId(), 1.0, "Vol 1");
        Path localArchive = appProperties.cacheDir().resolve("lib-" + library.getId()).resolve("rollback.cbz");
        Files.createDirectories(localArchive.getParent());
        Files.writeString(localArchive, "keep-me-on-rollback");

        ChapterEntity chapter = createCloudChapter(
                library.getId(), series.getId(), volume.getId(), 1.0, "Rollback Ch 1", localArchive, "gdrive-rollback-ch");
        Path coverFile = createCoverRecord(chapter.getId(), "covers/rollback-ch1.cover.jpg", "gdrive-rollback-cover");

        jdbcTemplate.execute("CREATE TRIGGER prevent_series_delete_test BEFORE DELETE ON series "
                + "WHEN OLD.id = " + series.getId()
                + " BEGIN SELECT RAISE(ABORT, 'simulated rollback'); END;");
        try {
            boolean rollbackFailed = false;
            try {
                MvcResult result = mockMvc.perform(delete("/api/series/{id}", series.getId())
                                .param("deleteRemote", "true")
                                .cookie(adminCookie, adminXsrf)
                                .header("X-XSRF-TOKEN", adminXsrf.getValue()))
                        .andReturn();
                int responseStatus = result.getResponse().getStatus();
                assertThat(responseStatus).isNotEqualTo(403);
                rollbackFailed = responseStatus >= 500;
            } catch (Exception e) {
                rollbackFailed = true;
            }
            assertThat(rollbackFailed)
                    .as("Series delete should fail with DB rollback error (5xx or exception), not 403")
                    .isTrue();
        } finally {
            jdbcTemplate.execute("DROP TRIGGER IF EXISTS prevent_series_delete_test");
        }

        // DB record, local archive, local cover, and remote Drive files must all remain intact.
        assertThat(seriesRepository.findById(series.getId())).isPresent();
        assertThat(Files.exists(localArchive)).isTrue();
        assertThat(Files.exists(coverFile)).isTrue();
        verify(gdriveStorageProvider, never()).delete(any(StorageLocation.class));
    }

    @Test
    void jwtTokenServiceFailsFastWhenSecretMissingOrTooShortAndWorksWithValidSecret() throws Exception {
        AppProperties emptyProps = new AppProperties(
                tempDataDir.toString(),
                null,
                new AppProperties.SecurityProperties(""),
                null,
                null
        );
        AppProperties blankProps = new AppProperties(
                tempDataDir.toString(),
                null,
                new AppProperties.SecurityProperties("   "),
                null,
                null
        );
        AppProperties shortProps = new AppProperties(
                tempDataDir.toString(),
                null,
                new AppProperties.SecurityProperties("too-short-secret-31-bytes-12345"),
                null,
                null
        );

        assertThatThrownBy(() -> new JwtTokenService(emptyProps))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("MANHWA_JWT_SECRET must be configured with at least 32 bytes");
        assertThatThrownBy(() -> new JwtTokenService(blankProps))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("MANHWA_JWT_SECRET must be configured with at least 32 bytes");
        assertThatThrownBy(() -> new JwtTokenService(shortProps))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("MANHWA_JWT_SECRET must be configured with at least 32 bytes");

        // Exact 32-byte secret succeeds and issues verifiable tokens
        AppProperties validProps = new AppProperties(
                tempDataDir.toString(),
                null,
                new AppProperties.SecurityProperties("0123456789abcdef0123456789abcdef"),
                null,
                null
        );
        JwtTokenService tokenService = new JwtTokenService(validProps);
        UserEntity user = new UserEntity();
        user.setId(42L);
        user.setUsername("jwtuser");
        user.setRole("USER");
        user.setTokenVersion(3);

        String token = tokenService.createToken(user);
        assertThat(tokenService.parseToken(token))
                .isPresent()
                .get()
                .satisfies(claims -> {
                    assertThat(claims.userId()).isEqualTo(42L);
                    assertThat(claims.username()).isEqualTo("jwtuser");
                    assertThat(claims.role()).isEqualTo("USER");
                    assertThat(claims.tokenVersion()).isEqualTo(3);
                });

        // End-to-end login + authenticated session check with valid configured secret
        mockMvc.perform(get("/api/auth/me").cookie(adminCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.username").value("p0admin"));
    }

    @Test
    void listSeriesSupportsPaginationHeadersAndBackwardCompatibility() throws Exception {
        LibraryEntity library = createLibrary("PaginationLib");
        createSeries(library.getId(), "Alpha");
        createSeries(library.getId(), "Beta");
        createSeries(library.getId(), "Gamma");
        createSeries(library.getId(), "Delta");
        createSeries(library.getId(), "Epsilon");

        // Page 0, size 2 (sorted by title: Alpha, Beta, Delta, Epsilon, Gamma)
        mockMvc.perform(get("/api/series")
                        .param("libraryId", String.valueOf(library.getId()))
                        .param("sort", "title")
                        .param("page", "0")
                        .param("size", "2")
                        .cookie(adminCookie))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Total-Count", "5"))
                .andExpect(header().string("X-Page", "0"))
                .andExpect(header().string("X-Page-Size", "2"))
                .andExpect(header().string("X-Has-More", "true"))
                .andExpect(jsonPath("$", hasSize(2)))
                .andExpect(jsonPath("$[*].title", contains("Alpha", "Beta")));

        // Page 2 (last page), size 2 -> 1 remaining item
        mockMvc.perform(get("/api/series")
                        .param("libraryId", String.valueOf(library.getId()))
                        .param("sort", "title")
                        .param("page", "2")
                        .param("size", "2")
                        .cookie(adminCookie))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Total-Count", "5"))
                .andExpect(header().string("X-Page", "2"))
                .andExpect(header().string("X-Page-Size", "2"))
                .andExpect(header().string("X-Has-More", "false"))
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[*].title", contains("Gamma")));

        // Out-of-range page returns empty array with accurate metadata headers
        mockMvc.perform(get("/api/series")
                        .param("libraryId", String.valueOf(library.getId()))
                        .param("sort", "title")
                        .param("page", "5")
                        .param("size", "2")
                        .cookie(adminCookie))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Total-Count", "5"))
                .andExpect(header().string("X-Page", "5"))
                .andExpect(header().string("X-Page-Size", "2"))
                .andExpect(header().string("X-Has-More", "false"))
                .andExpect(jsonPath("$", hasSize(0)));

        // Size clamping: size=0 -> 1, size=999 -> 500
        mockMvc.perform(get("/api/series")
                        .param("libraryId", String.valueOf(library.getId()))
                        .param("sort", "title")
                        .param("page", "0")
                        .param("size", "0")
                        .cookie(adminCookie))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Page-Size", "1"))
                .andExpect(header().string("X-Has-More", "true"))
                .andExpect(jsonPath("$", hasSize(1)));

        mockMvc.perform(get("/api/series")
                        .param("libraryId", String.valueOf(library.getId()))
                        .param("sort", "title")
                        .param("page", "0")
                        .param("size", "999")
                        .cookie(adminCookie))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Page-Size", "500"))
                .andExpect(header().string("X-Has-More", "false"))
                .andExpect(jsonPath("$", hasSize(5)));

        // Omitting page/size preserves full list backward compatibility
        mockMvc.perform(get("/api/series")
                        .param("libraryId", String.valueOf(library.getId()))
                        .param("sort", "title")
                        .cookie(adminCookie))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Total-Count", "5"))
                .andExpect(header().string("X-Page", "0"))
                .andExpect(header().string("X-Page-Size", "5"))
                .andExpect(header().string("X-Has-More", "false"))
                .andExpect(jsonPath("$", hasSize(5)));
    }

    private LibraryEntity createLibrary(String name) {
        LibraryEntity lib = new LibraryEntity();
        lib.setName(name);
        lib.setType("MANGA");
        lib.setGroupingMode("AUTO_SERIES");
        lib.setDefaultStorageType("LOCAL");
        return libraryRepository.save(lib);
    }

    private SeriesEntity createSeries(long libraryId, String title) {
        SeriesEntity series = new SeriesEntity();
        series.setLibraryId(libraryId);
        series.setTitle(title);
        series.setSortTitle(title.toLowerCase());
        return seriesRepository.save(series);
    }

    private VolumeEntity createVolume(long seriesId, double number, String name) {
        VolumeEntity vol = new VolumeEntity();
        vol.setSeriesId(seriesId);
        vol.setVolumeNumber(number);
        vol.setName(name);
        return volumeRepository.save(vol);
    }

    private ChapterEntity createCloudChapter(
            long libraryId,
            long seriesId,
            long volumeId,
            double number,
            String title,
            Path localPath,
            String gdriveFileId
    ) {
        ChapterEntity ch = new ChapterEntity();
        ch.setLibraryId(libraryId);
        ch.setSeriesId(seriesId);
        ch.setVolumeId(volumeId);
        ch.setChapterNumber(number);
        ch.setTitle(title);
        ch.setOriginalFilename(localPath.getFileName().toString());
        ch.setOriginalChecksum("chk-" + gdriveFileId);
        ch.setFileFormat("CBZ");
        ch.setFileSize(1024L);
        ch.setTotalPages(10);
        ch.setStorageType("GDRIVE_ENC");
        ch.setLocalPath(localPath.toAbsolutePath().normalize().toString());
        ch.setGdriveFileId(gdriveFileId);
        ch.setEncryptedName(gdriveFileId + ".enc");
        ch.setKeyId("key-1");
        ch.setCached(true);
        return chapterRepository.save(ch);
    }

    private Path createCoverRecord(long chapterId, String relativeLocalPath, String gdriveFileId) throws Exception {
        Path coverPath = appProperties.localStorageDir().resolve(relativeLocalPath);
        Files.createDirectories(coverPath.getParent());
        Files.writeString(coverPath, "cover-bytes");

        ChapterCoverFileEntity cover = new ChapterCoverFileEntity();
        cover.setChapterId(chapterId);
        cover.setSuffix(".cover.jpg");
        cover.setChecksum("cover-chk-" + chapterId);
        cover.setLocalPath(relativeLocalPath);
        cover.setThumbnailPath("lib-1/thumb-" + chapterId + ".jpg");
        cover.setGdriveFileId(gdriveFileId);
        cover.setEncryptedName(gdriveFileId + ".enc");
        cover.setKeyId("key-1");
        cover.setRemoteChecksum("cover-chk-" + chapterId);
        coverFileRepository.save(cover);
        return coverPath;
    }
}
