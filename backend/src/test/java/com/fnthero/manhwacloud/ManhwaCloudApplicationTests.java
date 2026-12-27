package com.fnthero.manhwacloud;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fnthero.manhwacloud.api.ApiDtos;
import com.fnthero.manhwacloud.config.AppProperties;
import com.fnthero.manhwacloud.config.DataDirectoryInitializer;
import com.fnthero.manhwacloud.domain.ChapterRepository;
import com.fnthero.manhwacloud.domain.LibraryEntity;
import com.fnthero.manhwacloud.domain.LibraryRepository;
import com.fnthero.manhwacloud.domain.ReadingListEntity;
import com.fnthero.manhwacloud.domain.ReadingListItemEntity;
import com.fnthero.manhwacloud.domain.ReadingListItemRepository;
import com.fnthero.manhwacloud.domain.ReadingListRepository;
import com.fnthero.manhwacloud.domain.SeriesEntity;
import com.fnthero.manhwacloud.domain.SeriesRepository;
import com.fnthero.manhwacloud.domain.SmartFilterEntity;
import com.fnthero.manhwacloud.domain.SmartFilterRepository;
import com.fnthero.manhwacloud.domain.TagRepository;
import com.fnthero.manhwacloud.domain.UserEntity;
import com.fnthero.manhwacloud.domain.UserRepository;
import com.fnthero.manhwacloud.ingest.IngestWorkerService;
import com.fnthero.manhwacloud.metadata.SeriesTagService;
import com.fnthero.manhwacloud.security.AuthenticatedUser;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ManhwaCloudApplicationTests {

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
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private AppProperties appProperties;

    @Autowired
    private SeriesTagService seriesTagService;

    @Autowired
    private TagRepository tagRepository;

    @Autowired
    private LibraryRepository libraryRepository;

    @Autowired
    private SeriesRepository seriesRepository;

    @Autowired
    private ChapterRepository chapterRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private SmartFilterRepository smartFilterRepository;

    @Autowired
    private ReadingListRepository readingListRepository;

    @Autowired
    private ReadingListItemRepository readingListItemRepository;

    @Autowired
    private IngestWorkerService ingestWorkerService;

    @Test
    void contextLoadsAndFlywayV1AppliedWithSqlitePragmas() {
        assertThat(appProperties.basePath()).isEqualTo(tempDataDir.toAbsolutePath().normalize());

        Integer appliedMigrations = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM flyway_schema_history WHERE version = '1' AND success = 1",
                Integer.class
        );
        assertThat(appliedMigrations).isEqualTo(1);

        List<String> tables = jdbcTemplate.queryForList(
                "SELECT name FROM sqlite_master WHERE type = 'table'",
                String.class
        );
        assertThat(tables).contains(
                "libraries",
                "series",
                "volumes",
                "chapters",
                "chapter_pages",
                "users",
                "user_library_access",
                "reader_settings",
                "reading_progress",
                "tags",
                "series_tags",
                "collections",
                "collection_series",
                "reading_lists",
                "reading_list_items",
                "smart_filters",
                "oauth_tokens",
                "ingest_jobs",
                "backup_history"
        );

        String journalMode = jdbcTemplate.queryForObject("PRAGMA journal_mode", String.class);
        Integer foreignKeys = jdbcTemplate.queryForObject("PRAGMA foreign_keys", Integer.class);
        assertThat(journalMode).isEqualToIgnoringCase("wal");
        assertThat(foreignKeys).isEqualTo(1);
    }

    @Test
    void createsPageThumbnailsWhileReadingAndOnDemand() throws Exception {
        LibraryEntity library = new LibraryEntity();
        library.setName("Page previews");
        library.setType("MANGA");
        library.setGroupingMode("AUTO_SERIES");
        library.setDefaultStorageType("LOCAL");
        library = libraryRepository.save(library);

        Path cbz = createCbzWithComicInfo(tempDataDir.resolve("watch/previews 01.cbz"),
                "<ComicInfo><Series>Page previews</Series><Number>1</Number></ComicInfo>", 2);
        assertThat(ingestWorkerService.ingestFile(library.getId(), cbz).getStatus()).isEqualTo("DONE");
        long chapterId = chapterRepository.findByLibraryIdOrderByIdAsc(library.getId()).getFirst().getId();
        String pages = "/api/chapters/" + chapterId + "/pages";
        jdbcTemplate.update("INSERT INTO users(username, password_hash, library_access_mode) VALUES ('preview', 'unused', 'ALL')");
        long readerId = jdbcTemplate.queryForObject("SELECT id FROM users WHERE username = 'preview'", Long.class);
        jdbcTemplate.update("INSERT INTO user_permissions VALUES (?, 'PAGE_STREAMING')", readerId);
        var readerAuth = authentication(new UsernamePasswordAuthenticationToken(
                new AuthenticatedUser(readerId, "preview", "USER", "ADULT"),
                null,
                List.of(new SimpleGrantedAuthority("ROLE_USER"))
        ));

        mockMvc.perform(get(pages + "/2/thumbnail")).andExpect(status().isUnauthorized());
        mockMvc.perform(get(pages).with(readerAuth))
                .andExpect(jsonPath("$[0].thumbnailGenerated").value(false))
                .andExpect(jsonPath("$[0].width").value(0))
                .andExpect(jsonPath("$[0].height").value(0))
                .andExpect(jsonPath("$[1].thumbnailGenerated").value(false));

        mockMvc.perform(get(pages + "/1").with(readerAuth))
                .andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.IMAGE_PNG));
        mockMvc.perform(get(pages).with(readerAuth))
                .andExpect(jsonPath("$[0].thumbnailGenerated").value(true))
                .andExpect(jsonPath("$[0].width").value(64))
                .andExpect(jsonPath("$[0].height").value(96))
                .andExpect(jsonPath("$[1].thumbnailGenerated").value(false));

        byte[] image = mockMvc.perform(get(pages + "/2/thumbnail").with(readerAuth))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(new MediaType("image", "*")))
                .andReturn().getResponse().getContentAsByteArray();
        assertThat(image).isNotEmpty();
        mockMvc.perform(get(pages + "/2/thumbnail").with(readerAuth))
                .andExpect(content().bytes(image));
        mockMvc.perform(get(pages).with(readerAuth))
                .andExpect(jsonPath("$[1].thumbnailGenerated").value(true));
    }

    @Test
    void readerSettingsEnforcesUniqueConstraintForSharedUserIdZero() {
        String insertSql = """
                INSERT INTO reader_settings (scope_type, scope_id, user_id, device_key, read_direction, page_size)
                VALUES (?, ?, ?, ?, ?, ?)
                """;

        jdbcTemplate.update(insertSql, "LIBRARY", 101L, 0L, "DEFAULT", "RTL", 2);

        assertThatThrownBy(() ->
                jdbcTemplate.update(insertSql, "LIBRARY", 101L, 0L, "DEFAULT", "LTR", 1)
        )
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("SQLITE_CONSTRAINT_UNIQUE")
                .hasMessageContaining("reader_settings.scope_type, reader_settings.scope_id, reader_settings.user_id, reader_settings.device_key");
    }

    @Test
    void healthEndpointReturns200AndProtectedApiRequiresAuthentication() throws Exception {
        mockMvc.perform(get("/api/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"))
                .andExpect(jsonPath("$.service").value("manhwa-cloud"))
                .andExpect(jsonPath("$.timestamp").isNotEmpty());

        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));

        mockMvc.perform(get("/api/protected-check"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void seriesTagServiceSyncsAndResolvesNormalizedTags() throws Exception {
        // 1. Verify Flyway V7 migration applied & smart_filters new columns + index exist
        Integer v7Applied = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM flyway_schema_history WHERE version = '7' AND success = 1",
                Integer.class
        );
        assertThat(v7Applied).isEqualTo(1);

        List<String> smartFilterColumns = jdbcTemplate.queryForList(
                "SELECT name FROM pragma_table_info('smart_filters')",
                String.class
        );
        assertThat(smartFilterColumns).contains("is_pinned", "sort_order");

        List<String> smartFilterIndexes = jdbcTemplate.queryForList(
                "SELECT name FROM pragma_index_list('smart_filters')",
                String.class
        );
        assertThat(smartFilterIndexes).contains("idx_smart_filters_user_pinned");

        // 2. Verify new domain entities & repositories (SmartFilter, ReadingList, ReadingListItem)
        UserEntity user = new UserEntity();
        user.setUsername("tagtester-" + System.nanoTime());
        user.setPasswordHash("hashed");
        user.setRole("ADMIN");
        user = userRepository.save(user);

        SmartFilterEntity sf1 = new SmartFilterEntity();
        sf1.setUserId(user.getId());
        sf1.setName("액션 완결작");
        sf1.setFilterJson("{\"tags\":[\"액션\"],\"publicationStatuses\":[\"COMPLETED\"]}");
        sf1.setPinned(true);
        sf1.setSortOrder(2);
        sf1 = smartFilterRepository.save(sf1);

        SmartFilterEntity sf2 = new SmartFilterEntity();
        sf2.setUserId(user.getId());
        sf2.setName("미고정 필터");
        sf2.setFilterJson("{}");
        sf2.setPinned(false);
        sf2.setSortOrder(1);
        smartFilterRepository.save(sf2);

        assertThat(smartFilterRepository.findByUserIdOrderBySortOrderAscIdAsc(user.getId()))
                .extracting(SmartFilterEntity::getName)
                .containsExactly("미고정 필터", "액션 완결작");
        assertThat(smartFilterRepository.findByUserIdAndPinnedTrueOrderBySortOrderAscIdAsc(user.getId()))
                .extracting(SmartFilterEntity::getId)
                .containsExactly(sf1.getId());
        assertThat(smartFilterRepository.findByUserIdAndName(user.getId(), "액션 완결작")).isPresent();

        // 3. Verify SeriesTagService normalization, deduplication, TagEntity reuse, and Korean/ASCII sorting
        LibraryEntity lib = new LibraryEntity();
        lib.setName("TagTestLib-" + System.nanoTime());
        lib.setType("MANGA");
        lib.setGroupingMode("AUTO_SERIES");
        lib.setDefaultStorageType("LOCAL");
        lib = libraryRepository.save(lib);

        SeriesEntity s1 = new SeriesEntity();
        s1.setLibraryId(lib.getId());
        s1.setTitle("나 혼자만 레벨업");
        s1.setSortTitle("나 혼자만 레벨업");
        s1 = seriesRepository.save(s1);

        SeriesEntity s2 = new SeriesEntity();
        s2.setLibraryId(lib.getId());
        s2.setTitle("전지적 독자 시점");
        s2.setSortTitle("전지적 독자 시점");
        s2 = seriesRepository.save(s2);

        seriesTagService.syncSeriesTags(s1.getId(), List.of("  판타지 ", "액션", "", "   ", "Action", "ACTION", "액션"));
        assertThat(seriesTagService.getTagsBySeriesId(s1.getId()))
                .containsExactly("Action", "액션", "판타지");

        // Reusing case-insensitive TagEntity on another series ("action" -> existing "Action")
        seriesTagService.syncSeriesTags(s2.getId(), List.of("action", "헌터물"));
        assertThat(seriesTagService.getTagsBySeriesId(s2.getId()))
                .containsExactly("Action", "헌터물");
        assertThat(tagRepository.findByNameIgnoreCase("ACTION")).isPresent();

        Map<Long, List<String>> batchTags = seriesTagService.getTagsBySeriesIds(List.of(s1.getId(), s2.getId()));
        assertThat(batchTags.get(s1.getId())).containsExactly("Action", "액션", "판타지");
        assertThat(batchTags.get(s2.getId())).containsExactly("Action", "헌터물");

        // Replacing tags removes stale series_tags links
        seriesTagService.syncSeriesTags(s1.getId(), List.of("먼치킨"));
        assertThat(seriesTagService.getTagsBySeriesId(s1.getId())).containsExactly("먼치킨");

        // 4. Verify IngestPersistenceHelper merges ComicInfo genres + tags with existing series tags
        Path cbz1 = createCbzWithComicInfo(
                tempDataDir.resolve("watch/태그병합작 01화.cbz"),
                """
                <ComicInfo>
                  <Series>태그병합작</Series>
                  <Number>1</Number>
                  <Genre>판타지, 액션</Genre>
                  <Tags>회귀</Tags>
                </ComicInfo>
                """
        );
        Path cbz2 = createCbzWithComicInfo(
                tempDataDir.resolve("watch/태그병합작 02화.cbz"),
                """
                <ComicInfo>
                  <Series>태그병합작</Series>
                  <Number>2</Number>
                  <Genre>액션</Genre>
                  <Tags>던전</Tags>
                </ComicInfo>
                """
        );
        assertThat(ingestWorkerService.ingestFile(lib.getId(), cbz1).getStatus()).isEqualTo("DONE");
        assertThat(ingestWorkerService.ingestFile(lib.getId(), cbz2).getStatus()).isEqualTo("DONE");

        SeriesEntity ingestedSeries = seriesRepository
                .findByLibraryIdAndTitleIgnoreCaseAndWebtoonFolderPathIsNull(lib.getId(), "태그병합작").orElseThrow();
        assertThat(seriesTagService.getTagsBySeriesId(ingestedSeries.getId()))
                .containsExactly("던전", "액션", "판타지", "회귀");

        // Verify ReadingList + ReadingListItem repositories with ingested chapter
        Long ingestedChapterId = chapterRepository.findBySeriesIdOrderByChapterNumberAsc(ingestedSeries.getId()).get(0).getId();
        ReadingListEntity rl = new ReadingListEntity();
        rl.setUserId(user.getId());
        rl.setName("정주행 코스");
        rl.setDescription("추천 정주행 순서");
        rl = readingListRepository.save(rl);

        ReadingListItemEntity rli = new ReadingListItemEntity();
        rli.setReadingListId(rl.getId());
        rli.setChapterId(ingestedChapterId);
        rli.setSortOrder(0);
        readingListItemRepository.save(rli);

        assertThat(readingListRepository.findByUserIdOrderByUpdatedAtDesc(user.getId())).hasSize(1);
        assertThat(readingListItemRepository.findByReadingListIdOrderBySortOrderAscIdAsc(rl.getId())).hasSize(1);
        assertThat(readingListItemRepository.findByReadingListIdAndChapterId(rl.getId(), ingestedChapterId)).isPresent();

        // 5. Verify SeriesController PUT /api/series/{id}, GET /api/series, GET /api/series/{id}, and ApiDtos
        var adminAuth = new UsernamePasswordAuthenticationToken(
                new AuthenticatedUser(user.getId(), user.getUsername(), "ADMIN", "ADULT"),
                null,
                List.of(new SimpleGrantedAuthority("ROLE_ADMIN"))
        );

        mockMvc.perform(put("/api/series/" + ingestedSeries.getId())
                        .with(authentication(adminAuth))
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "title": "태그병합작",
                                  "tags": ["판타지", "  성좌물 "]
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tags[0]").value("성좌물"))
                .andExpect(jsonPath("$.tags[1]").value("판타지"));

        mockMvc.perform(get("/api/series/" + ingestedSeries.getId()).with(authentication(adminAuth)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.series.tags[0]").value("성좌물"))
                .andExpect(jsonPath("$.series.tags[1]").value("판타지"));

        mockMvc.perform(get("/api/series")
                        .param("libraryId", String.valueOf(lib.getId()))
                        .param("query", "태그병합작")
                        .with(authentication(adminAuth)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].tags[0]").value("성좌물"))
                .andExpect(jsonPath("$[0].tags[1]").value("판타지"));

        // Omitting "tags" in PUT /api/series/{id} preserves existing tags
        mockMvc.perform(put("/api/series/" + ingestedSeries.getId())
                        .with(authentication(adminAuth))
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "title": "태그병합작",
                                  "author": "작가미상"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.author").value("작가미상"))
                .andExpect(jsonPath("$.tags[0]").value("성좌물"))
                .andExpect(jsonPath("$.tags[1]").value("판타지"));

        // Verify ApiDtos.DashboardResponseDto 3-arg and 4-arg constructors + CustomShelfDto
        ApiDtos.DashboardResponseDto legacyDto = new ApiDtos.DashboardResponseDto(List.of(), List.of(), List.of());
        assertThat(legacyDto.customShelves()).isEmpty();
        ApiDtos.CustomShelfDto shelfDto = new ApiDtos.CustomShelfDto(sf1.getId(), sf1.getName(), 1, List.of());
        ApiDtos.DashboardResponseDto fullDto = new ApiDtos.DashboardResponseDto(List.of(), List.of(), List.of(), List.of(shelfDto));
        assertThat(fullDto.customShelves()).hasSize(1);
    }

    private static Path createCbzWithComicInfo(Path target, String comicInfoXml) throws Exception {
        return createCbzWithComicInfo(target, comicInfoXml, 1);
    }

    private static Path createCbzWithComicInfo(Path target, String comicInfoXml, int pageCount) throws Exception {
        Files.createDirectories(target.getParent());
        BufferedImage img = new BufferedImage(64, 96, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setColor(Color.BLUE);
        g.fillRect(0, 0, 64, 64);
        g.dispose();
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        ImageIO.write(img, "png", baos);
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(target))) {
            zos.putNextEntry(new ZipEntry("ComicInfo.xml"));
            zos.write(comicInfoXml.getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
            for (int page = 1; page <= pageCount; page++) {
                zos.putNextEntry(new ZipEntry("%03d.png".formatted(page)));
                zos.write(baos.toByteArray());
                zos.closeEntry();
            }
        }
        return target;
    }
}
