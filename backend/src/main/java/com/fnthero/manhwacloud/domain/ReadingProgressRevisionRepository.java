package com.fnthero.manhwacloud.domain;

import java.util.HashMap;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class ReadingProgressRevisionRepository {

    private final JdbcTemplate jdbc;

    public ReadingProgressRevisionRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public long get(long userId, long chapterId) {
        return jdbc.query("""
                SELECT revision FROM reading_progress_revisions WHERE user_id = ? AND chapter_id = ?
                """, (rs, row) -> rs.getLong(1), userId, chapterId).stream().findFirst().orElse(0L);
    }

    public Map<Long, Long> findByUserAndSeries(long userId, long seriesId) {
        return jdbc.query("""
                SELECT r.chapter_id, r.revision FROM reading_progress_revisions r
                JOIN chapters c ON c.id = r.chapter_id
                WHERE r.user_id = ? AND c.series_id = ?
                """, rows -> {
            Map<Long, Long> revisions = new HashMap<>();
            while (rows.next()) {
                revisions.put(rows.getLong(1), rows.getLong(2));
            }
            return revisions;
        }, userId, seriesId);
    }
}
