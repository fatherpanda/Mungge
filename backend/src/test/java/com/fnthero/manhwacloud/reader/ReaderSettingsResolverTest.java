package com.fnthero.manhwacloud.reader;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fnthero.manhwacloud.config.DataDirectoryInitializer;
import com.fnthero.manhwacloud.domain.ChapterEntity;
import com.fnthero.manhwacloud.domain.ChapterRepository;
import com.fnthero.manhwacloud.domain.LibraryEntity;
import com.fnthero.manhwacloud.domain.LibraryRepository;
import com.fnthero.manhwacloud.domain.SeriesEntity;
import com.fnthero.manhwacloud.domain.SeriesRepository;
import com.fnthero.manhwacloud.domain.VolumeEntity;
import com.fnthero.manhwacloud.domain.VolumeRepository;
import com.fnthero.manhwacloud.security.AuthenticatedUser;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ReaderSettingsResolverTest {

    @TempDir
    static Path tempDataDir;

    @DynamicPropertySource
    static void registerProperties(DynamicPropertyRegistry registry) {
        DataDirectoryInitializer.ensureDirectories(tempDataDir);
        registry.add("manhwa.data-dir", () -> tempDataDir.toAbsolutePath().toString());
    }

    @Autowired
    private ReaderSettingsResolver resolver;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private LibraryRepository libraryRepository;

    @Autowired
    private SeriesRepository seriesRepository;

    @Autowired
    private VolumeRepository volumeRepository;

    @Autowired
    private ChapterRepository chapterRepository;

    @Test
    void resolvesFiveLevelInheritanceAndPerChapterFirstPageSingleOverride() throws Exception {
        LibraryEntity lib = new LibraryEntity();
        lib.setName("MangaTestLib-" + System.nanoTime());
        lib.setType("MANGA");
        lib = libraryRepository.save(lib);

        SeriesEntity series = new SeriesEntity();
        series.setLibraryId(lib.getId());
        series.setTitle("Test Manga");
        series.setSortTitle("Test Manga");
        series = seriesRepository.save(series);

        VolumeEntity volume = new VolumeEntity();
        volume.setSeriesId(series.getId());
        volume.setVolumeNumber(1.0);
        volume.setName("Vol. 1");
        volume = volumeRepository.save(volume);

        ChapterEntity chapter = new ChapterEntity();
        chapter.setLibraryId(lib.getId());
        chapter.setSeriesId(series.getId());
        chapter.setVolumeId(volume.getId());
        chapter.setChapterNumber(1.0);
        chapter.setTitle("Ch. 1");
        chapter.setFileFormat("CBZ");
        chapter.setOriginalFilename("test-ch1.cbz");
        chapter.setOriginalChecksum("checksum-" + System.nanoTime());
        chapter = chapterRepository.save(chapter);

        long userMe = 42L;
        jdbc.update("INSERT INTO users(id, username, password_hash, library_access_mode) VALUES (?, 'reader', 'unused', 'ALL')", userMe);
        long userOther = 99L;

        assertThat(resolver.resolveForChapter(chapter.getId(), userMe).settings().webtoonSideMargin()).isZero();
        assertThat(resolver.resolveForChapter(chapter.getId(), userMe).settings().fitMode()).isEqualTo("screen");

        // Level 1: LIBRARY (shared userId=0)
        resolver.upsert("LIBRARY", lib.getId(), 0L, "RTL", 2, true, "slide", 10, false, "height", false, "dark");

        // Level 2: SERIES (shared userId=0) -> overrides backgroundTheme, pageEffect
        resolver.upsert("SERIES", series.getId(), 0L, null, null, null, "fade", null, false, null, false, "sepia");

        // Level 3: SERIES (personal userId=42) -> overrides the inherited margin, even at 0%, and fitMode
        updateSeriesSettings(series.getId(), userMe, "\"webtoonSideMargin\": 0")
                .andExpect(status().isNoContent());
        updateSeriesSettings(series.getId(), userMe, "\"fitMode\": \"width\"")
                .andExpect(status().isNoContent());
        updateSeriesSettings(series.getId(), userMe, "\"readDirection\": \"RTL\"")
                .andExpect(status().isNoContent());
        updateSeriesSettings(series.getId(), userMe, "\"webtoonSideMargin\": 41")
                .andExpect(status().isBadRequest());
        updateSeriesSettings(series.getId(), userMe, "\"fitMode\": \"invalid\"")
                .andExpect(status().isBadRequest());

        updateSeriesSettings(series.getId(), userMe, "\"brightness\":80,\"contrast\":120,\"gutter\":12,\"autoHideMs\":0")
                .andExpect(status().isNoContent());
        var controls = resolver.resolveForChapter(chapter.getId(), userMe, "PHONE").settings();
        assertThat(controls.brightness()).isEqualTo(80);
        assertThat(controls.contrast()).isEqualTo(120);
        assertThat(controls.gutter()).isEqualTo(12);
        assertThat(controls.autoHideMs()).isZero();
        updateSeriesSettings(series.getId(), userMe, "\"brightness\":0").andExpect(status().isBadRequest());
        updateSeriesSettings(series.getId(), userMe, "\"brightness\":null").andExpect(status().isNoContent());
        assertThat(resolver.resolveForChapter(chapter.getId(), userMe).settings().brightness()).isEqualTo(100);

        // Level 4: CHAPTER (shared userId=0) -> overrides firstPageSingle=false for this book
        resolver.upsert("CHAPTER", chapter.getId(), 0L, null, null, false, null, null, false, null, false, null);

        // Level 5: CHAPTER (personal userId=42) -> overrides pageSize=1
        resolver.upsert("CHAPTER", chapter.getId(), userMe, null, 1, null, null, null, false, null, false, null);

        // Verify full 5-level merge for userMe (42)
        ReaderSettingsResolver.ResolvedResponse forMe = resolver.resolveForChapter(chapter.getId(), userMe);
        assertThat(forMe.settings().readDirection()).isEqualTo("RTL");
        assertThat(forMe.sources().readDirection()).isEqualTo("SERIES");

        assertThat(forMe.settings().backgroundTheme()).isEqualTo("sepia");
        assertThat(forMe.sources().backgroundTheme()).isEqualTo("SERIES");

        assertThat(forMe.settings().pageEffect()).isEqualTo("fade");
        assertThat(forMe.sources().pageEffect()).isEqualTo("SERIES");

        assertThat(forMe.settings().webtoonSideMargin()).isZero();
        assertThat(forMe.sources().webtoonSideMargin()).isEqualTo("SERIES");

        assertThat(forMe.settings().fitMode()).isEqualTo("width");
        assertThat(forMe.sources().fitMode()).isEqualTo("SERIES");

        assertThat(forMe.settings().firstPageSingle()).isFalse();
        assertThat(resolver.firstPages(List.of(chapter), userMe)).containsEntry(chapter.getId(), false);
        assertThat(forMe.sources().firstPageSingle()).isEqualTo("CHAPTER");

        assertThat(forMe.settings().pageSize()).isEqualTo(1);
        assertThat(forMe.sources().pageSize()).isEqualTo("CHAPTER");

        // Verify another user (99) only inherits shared levels (1, 2, 4) and not userMe's personal overrides
        ReaderSettingsResolver.ResolvedResponse forOther = resolver.resolveForChapter(chapter.getId(), userOther);
        assertThat(forOther.settings().readDirection()).isEqualTo("RTL");
        assertThat(forOther.settings().pageSize()).isEqualTo(2);
        assertThat(forOther.sources().pageSize()).isEqualTo("LIBRARY");
        assertThat(forOther.settings().webtoonSideMargin()).isEqualTo(10);
        assertThat(forOther.sources().webtoonSideMargin()).isEqualTo("LIBRARY");
        assertThat(forOther.settings().fitMode()).isEqualTo("height");
        assertThat(forOther.sources().fitMode()).isEqualTo("LIBRARY");
        assertThat(forOther.settings().backgroundTheme()).isEqualTo("sepia");
        assertThat(forOther.settings().firstPageSingle()).isFalse();
        assertThat(forOther.sources().firstPageSingle()).isEqualTo("CHAPTER");

        updateSeriesSettings(series.getId(), userMe, "\"webtoonSideMargin\": null, \"fitMode\": null")
                .andExpect(status().isNoContent());
        ReaderSettingsResolver.ResolvedResponse restored = resolver.resolveForChapter(chapter.getId(), userMe);
        assertThat(restored.settings().webtoonSideMargin()).isEqualTo(10);
        assertThat(restored.sources().webtoonSideMargin()).isEqualTo("LIBRARY");
        assertThat(restored.settings().fitMode()).isEqualTo("height");
        assertThat(restored.sources().fitMode()).isEqualTo("LIBRARY");
        assertThat(restored.sources().readDirection()).isEqualTo("SERIES");
    }

    private ResultActions updateSeriesSettings(long seriesId, long userId, String field) throws Exception {
        var user = new AuthenticatedUser(userId, "reader", "USER", "ADULT");
        return mockMvc.perform(put("/api/reader-settings")
                .with(authentication(new UsernamePasswordAuthenticationToken(user, null, List.of())))
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"scopeType\":\"SERIES\",\"scopeId\":" + seriesId + "," + field + "}"));
    }
}
