package com.fnthero.manhwacloud.api;

import com.fnthero.manhwacloud.domain.SeriesEntity;
import com.fnthero.manhwacloud.security.ContentAccessService;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Builds parameterized SQLite queries for series search, filtering, sorting, and pagination.
 *
 * <p>All user-supplied values are bound via {@link NamedParameterJdbcTemplate} parameters and
 * LIKE wildcards ({@code %}, {@code _}, {@code \}) are escaped to prevent SQL injection and
 * unintended pattern expansion.</p>
 */
@Component
public class SmartFilterQueryBuilder {

    public record BuiltQuery(String sql, MapSqlParameterSource params) {
    }

    private static final String SERIES_SELECT_COLUMNS = """
            s.id,
            s.library_id,
            s.title,
            s.source_title,
            s.title_locked,
            s.cover_locked,
            s.sort_title,
            s.localized_title,
            s.webtoon_folder_path,
            s.summary,
            s.author,
            s.artist,
            s.publisher,
            s.publication_status,
            s.age_rating,
            s.cover_path,
            s.total_pages,
            s.created_at,
            s.updated_at
            """;

    private static final Set<String> SUPPORTED_READ_STATUSES = Set.of("ALL", "UNREAD", "READING", "COMPLETED");
    private static final Set<String> SUPPORTED_SORT_KEYS = Set.of(
            "title", "sorttitle", "recent", "updatedat", "createdat", "progress", "chaptercount"
    );

    private static final String SORT_TITLE_TIEBREAKER =
            "CASE WHEN s.sort_title IS NULL THEN 1 ELSE 0 END ASC, LOWER(s.sort_title) ASC, s.id ASC";

    private static final RowMapper<SeriesEntity> SERIES_ROW_MAPPER = (rs, rowNum) -> {
        SeriesEntity series = new SeriesEntity();
        series.setId(rs.getLong("id"));
        series.setLibraryId(rs.getLong("library_id"));
        series.setTitle(rs.getString("title"));
        series.setSourceTitle(rs.getString("source_title"));
        series.setTitleLocked(rs.getInt("title_locked") != 0);
        series.setCoverLocked(rs.getInt("cover_locked") != 0);
        series.setSortTitle(rs.getString("sort_title"));
        series.setLocalizedTitle(rs.getString("localized_title"));
        series.setWebtoonFolderPath(rs.getString("webtoon_folder_path"));
        series.setSummary(rs.getString("summary"));
        series.setAuthor(rs.getString("author"));
        series.setArtist(rs.getString("artist"));
        series.setPublisher(rs.getString("publisher"));
        series.setPublicationStatus(rs.getString("publication_status"));
        series.setAgeRating(rs.getString("age_rating"));
        series.setCoverPath(rs.getString("cover_path"));
        series.setTotalPages(rs.getInt("total_pages"));
        series.setCreatedAt(rs.getString("created_at"));
        series.setUpdatedAt(rs.getString("updated_at"));
        return series;
    };

    private final NamedParameterJdbcTemplate namedJdbc;

    public SmartFilterQueryBuilder(NamedParameterJdbcTemplate namedJdbc) {
        this.namedJdbc = namedJdbc;
    }

    /**
     * Returns {@code true} when the given criteria can be faithfully evaluated in SQLite.
     * Falls back to in-memory evaluation for unknown sort keys/read statuses or queries containing
     * non-ASCII cased letters (SQLite's built-in {@code LOWER()} only folds ASCII characters).
     */
    public boolean canPushDown(SmartFilterCriteria criteria) {
        if (criteria == null) {
            return true;
        }
        String readStatus = criteria.readStatus() == null || criteria.readStatus().isBlank()
                ? "ALL"
                : criteria.readStatus().trim().toUpperCase(Locale.ROOT);
        if (!SUPPORTED_READ_STATUSES.contains(readStatus)) {
            return false;
        }
        String sortKey = criteria.sort() == null || criteria.sort().isBlank()
                ? "recent"
                : criteria.sort().trim().toLowerCase(Locale.ROOT);
        if (!SUPPORTED_SORT_KEYS.contains(sortKey)) {
            return false;
        }
        if (hasNonAsciiCasedLetter(criteria.query()) || hasNonAsciiCasedLetter(criteria.creator())) {
            return false;
        }
        if (criteria.tags() != null) {
            for (String tag : criteria.tags()) {
                if (hasNonAsciiCasedLetter(tag)) {
                    return false;
                }
            }
        }
        return true;
    }

    public BuiltQuery buildCountQuery(
            long userId,
            ContentAccessService.AccessContext access,
            SmartFilterCriteria criteria
    ) {
        StringBuilder sql = new StringBuilder("SELECT COUNT(*) FROM series s WHERE 1=1");
        MapSqlParameterSource params = new MapSqlParameterSource();
        appendWhereClauses(sql, params, userId, access, criteria);
        return new BuiltQuery(sql.toString(), params);
    }

    public BuiltQuery buildPageQuery(
            long userId,
            ContentAccessService.AccessContext access,
            SmartFilterCriteria criteria,
            Integer limit,
            Integer offset
    ) {
        StringBuilder sql = new StringBuilder("SELECT ")
                .append(SERIES_SELECT_COLUMNS)
                .append(" FROM series s WHERE 1=1");
        MapSqlParameterSource params = new MapSqlParameterSource();
        appendWhereClauses(sql, params, userId, access, criteria);
        sql.append(" ORDER BY ").append(buildOrderByClause(criteria != null ? criteria.sort() : null, params, userId));
        if (limit != null) {
            sql.append(" LIMIT :limit");
            params.addValue("limit", Math.max(0, limit));
            if (offset != null && offset > 0) {
                sql.append(" OFFSET :offset");
                params.addValue("offset", offset);
            }
        }
        return new BuiltQuery(sql.toString(), params);
    }

    public long countSeries(
            long userId,
            ContentAccessService.AccessContext access,
            SmartFilterCriteria criteria
    ) {
        BuiltQuery built = buildCountQuery(userId, access, criteria);
        Long count = namedJdbc.queryForObject(built.sql(), built.params(), Long.class);
        return count != null ? count : 0L;
    }

    public List<SeriesEntity> findSeriesPage(
            long userId,
            ContentAccessService.AccessContext access,
            SmartFilterCriteria criteria,
            Integer limit,
            Integer offset
    ) {
        BuiltQuery built = buildPageQuery(userId, access, criteria, limit, offset);
        return namedJdbc.query(built.sql(), built.params(), SERIES_ROW_MAPPER);
    }

    /**
     * Fetches {@code [totalChapters, cloudSyncedChapters]} counts for only the requested series IDs.
     */
    public Map<Long, int[]> fetchChapterCountsBySeriesIds(Collection<Long> seriesIds) {
        if (seriesIds == null || seriesIds.isEmpty()) {
            return Map.of();
        }
        Map<Long, int[]> counts = new HashMap<>();
        String sql = """
                SELECT series_id,
                       COUNT(*) AS total_chapters,
                       SUM(CASE WHEN UPPER(storage_type) = 'GDRIVE_ENC' THEN 1 ELSE 0 END) AS cloud_chapters
                FROM chapters
                WHERE series_id IN (:seriesIds)
                GROUP BY series_id
                """;
        MapSqlParameterSource params = new MapSqlParameterSource("seriesIds", seriesIds);
        namedJdbc.query(sql, params, rs -> {
            long seriesId = rs.getLong("series_id");
            int total = rs.getInt("total_chapters");
            int cloud = rs.getInt("cloud_chapters");
            counts.put(seriesId, new int[]{total, cloud});
        });
        return counts;
    }

    private static void appendWhereClauses(
            StringBuilder where,
            MapSqlParameterSource params,
            long userId,
            ContentAccessService.AccessContext access,
            SmartFilterCriteria criteria
    ) {
        if (access != null && !access.admin()) {
            if (!access.allLibraries() && access.allowedLibraryIds().isEmpty()) {
                where.append(" AND 1 = 0");
            } else if (!access.allLibraries()) {
                where.append(" AND s.library_id IN (:allowedLibraryIds)");
                params.addValue("allowedLibraryIds", access.allowedLibraryIds());
            }
            where.append("\n").append("""
                    AND (
                        s.age_rating IS NULL
                        OR TRIM(s.age_rating) = ''
                        OR CASE UPPER(TRIM(s.age_rating))
                             WHEN 'EVERYONE' THEN 0
                             WHEN 'TEEN' THEN 1
                             WHEN 'MATURE' THEN 2
                             WHEN 'ADULT' THEN 3
                             ELSE -1
                           END <= :maxAgeRank
                    )""");
            params.addValue("maxAgeRank", access.maxAgeRank());
        }

        if (criteria == null) {
            return;
        }

        if (criteria.libraryId() != null) {
            where.append(" AND s.library_id = :libraryId");
            params.addValue("libraryId", criteria.libraryId());
        }

        if (criteria.query() != null && !criteria.query().isBlank()) {
            String pattern = "%" + escapeLikePattern(criteria.query().trim().toLowerCase(Locale.ROOT)) + "%";
            where.append("\n").append("""
                    AND (
                        LOWER(COALESCE(s.title, '')) LIKE :query ESCAPE '\\'
                        OR LOWER(COALESCE(s.localized_title, '')) LIKE :query ESCAPE '\\'
                        OR LOWER(COALESCE(s.author, '')) LIKE :query ESCAPE '\\'
                        OR LOWER(COALESCE(s.artist, '')) LIKE :query ESCAPE '\\'
                        OR LOWER(COALESCE(s.publisher, '')) LIKE :query ESCAPE '\\'
                        OR EXISTS (
                            SELECT 1
                            FROM series_tags st
                            JOIN tags t ON t.id = st.tag_id
                            WHERE st.series_id = s.id
                              AND LOWER(t.name) LIKE :query ESCAPE '\\'
                        )
                    )""");
            params.addValue("query", pattern);
        }

        if (criteria.creator() != null && !criteria.creator().isBlank()) {
            String pattern = "%" + escapeLikePattern(criteria.creator().strip().toLowerCase(Locale.ROOT)) + "%";
            where.append("\n").append("""
                    AND (
                        LOWER(COALESCE(s.author, '')) LIKE :creator ESCAPE '\\'
                        OR LOWER(COALESCE(s.artist, '')) LIKE :creator ESCAPE '\\'
                    )""");
            params.addValue("creator", pattern);
        }

        Set<String> statusesUpper = toUpperSet(criteria.statuses());
        if (!statusesUpper.isEmpty()) {
            where.append(" AND UPPER(TRIM(s.publication_status)) IN (:statuses)");
            params.addValue("statuses", statusesUpper);
        }

        Set<String> ageRatingsUpper = toUpperSet(criteria.ageRatings());
        if (!ageRatingsUpper.isEmpty()) {
            where.append(" AND UPPER(TRIM(s.age_rating)) IN (:ageRatings)");
            params.addValue("ageRatings", ageRatingsUpper);
        }

        Set<String> tagsLower = toLowerSet(criteria.tags());
        if (!tagsLower.isEmpty()) {
            where.append("\n").append("""
                    AND s.id IN (
                        SELECT st_f.series_id
                        FROM series_tags st_f
                        JOIN tags t_f ON t_f.id = st_f.tag_id
                        WHERE LOWER(TRIM(t_f.name)) IN (:tags)
                        GROUP BY st_f.series_id
                        HAVING COUNT(DISTINCT LOWER(TRIM(t_f.name))) = :tagCount
                    )""");
            params.addValue("tags", tagsLower);
            params.addValue("tagCount", tagsLower.size());
        }

        if (Boolean.TRUE.equals(criteria.cacheOnly())) {
            where.append("\n").append("""
                    AND EXISTS (
                        SELECT 1
                        FROM chapters ch_c
                        WHERE ch_c.series_id = s.id
                          AND ch_c.is_cached = 1
                    )""");
        }

        String readStatusUpper = criteria.readStatus() == null || criteria.readStatus().isBlank()
                ? "ALL"
                : criteria.readStatus().trim().toUpperCase(Locale.ROOT);
        if (!"ALL".equals(readStatusUpper)) {
            params.addValue("readUserId", userId);
            switch (readStatusUpper) {
                case "UNREAD" -> where.append("\n").append("""
                        AND NOT EXISTS (
                            SELECT 1
                            FROM chapters ch_r
                            JOIN reading_progress rp_r ON rp_r.chapter_id = ch_r.id AND rp_r.user_id = :readUserId
                            WHERE ch_r.series_id = s.id
                              AND (rp_r.is_completed = 1 OR rp_r.current_page > 1)
                        )""");
                case "COMPLETED" -> where.append("\n").append("""
                        AND EXISTS (
                            SELECT 1
                            FROM chapters ch_r
                            WHERE ch_r.series_id = s.id
                        )
                        AND NOT EXISTS (
                            SELECT 1
                            FROM chapters ch_r
                            LEFT JOIN reading_progress rp_r ON rp_r.chapter_id = ch_r.id AND rp_r.user_id = :readUserId
                            WHERE ch_r.series_id = s.id
                              AND COALESCE(rp_r.is_completed, 0) <> 1
                        )""");
                case "READING" -> where.append("\n").append("""
                        AND EXISTS (
                            SELECT 1
                            FROM chapters ch_r
                            JOIN reading_progress rp_r ON rp_r.chapter_id = ch_r.id AND rp_r.user_id = :readUserId
                            WHERE ch_r.series_id = s.id
                              AND (rp_r.is_completed = 1 OR rp_r.current_page > 1)
                        )
                        AND EXISTS (
                            SELECT 1
                            FROM chapters ch_r
                            LEFT JOIN reading_progress rp_r ON rp_r.chapter_id = ch_r.id AND rp_r.user_id = :readUserId
                            WHERE ch_r.series_id = s.id
                              AND COALESCE(rp_r.is_completed, 0) <> 1
                        )""");
                default -> {
                    // Handled by canPushDown; no extra clause needed.
                }
            }
        }
    }

    private static String buildOrderByClause(String sort, MapSqlParameterSource params, long userId) {
        String key = (sort == null || sort.isBlank()) ? "recent" : sort.trim().toLowerCase(Locale.ROOT);
        return switch (key) {
            case "recent", "updatedat" ->
                    "COALESCE(julianday(s.updated_at), -1.0) DESC, " + SORT_TITLE_TIEBREAKER;
            case "createdat" ->
                    "COALESCE(julianday(s.created_at), -1.0) DESC, " + SORT_TITLE_TIEBREAKER;
            case "progress" -> {
                params.addValue("progressUserId", userId);
                yield """
                        COALESCE((
                            SELECT MAX(julianday(rp_s.last_read_at))
                            FROM chapters ch_s
                            JOIN reading_progress rp_s ON rp_s.chapter_id = ch_s.id AND rp_s.user_id = :progressUserId
                            WHERE ch_s.series_id = s.id
                        ), -1.0) DESC, """ + SORT_TITLE_TIEBREAKER;
            }
            case "chaptercount" -> """
                    (
                        SELECT COUNT(*)
                        FROM chapters ch_cnt
                        WHERE ch_cnt.series_id = s.id
                    ) DESC, """ + SORT_TITLE_TIEBREAKER;
            default -> SORT_TITLE_TIEBREAKER;
        };
    }

    static String escapeLikePattern(String raw) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder(raw.length() + 4);
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c == '\\' || c == '%' || c == '_') {
                sb.append('\\');
            }
            sb.append(c);
        }
        return sb.toString();
    }

    private static boolean hasNonAsciiCasedLetter(String value) {
        if (value == null || value.isEmpty()) {
            return false;
        }
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c > 127 && Character.isLetter(c) && Character.toLowerCase(c) != Character.toUpperCase(c)) {
                return true;
            }
        }
        return false;
    }

    private static Set<String> toUpperSet(List<String> values) {
        if (values == null || values.isEmpty()) {
            return Set.of();
        }
        Set<String> set = new LinkedHashSet<>(values.size());
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                set.add(value.trim().toUpperCase(Locale.ROOT));
            }
        }
        return set;
    }

    private static Set<String> toLowerSet(List<String> values) {
        if (values == null || values.isEmpty()) {
            return Set.of();
        }
        Set<String> set = new LinkedHashSet<>(values.size());
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                set.add(value.trim().toLowerCase(Locale.ROOT));
            }
        }
        return set;
    }
}
