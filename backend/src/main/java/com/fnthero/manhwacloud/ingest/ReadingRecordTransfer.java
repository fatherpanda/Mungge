package com.fnthero.manhwacloud.ingest;

import com.fnthero.manhwacloud.ingest.ChapterImportService.Impact;
import com.fnthero.manhwacloud.ingest.ChapterImportService.Job;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.server.ResponseStatusException;

final class ReadingRecordTransfer {
    private final JdbcTemplate jdbc;

    ReadingRecordTransfer(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    Impact impact(String id, long chapter, String layout) {
        return jdbc.queryForObject("""
                WITH records(page, bookmark) AS (
                    SELECT current_page, 0 FROM reading_progress WHERE chapter_id=? AND current_page>0
                    UNION ALL
                    SELECT page_number, 1 FROM page_bookmarks WHERE chapter_id=?
                ), plan AS (
                    SELECT bookmark, (?='SAME' OR m.new_page IS NOT NULL) AS matched
                    FROM records LEFT JOIN import_page_matches m ON m.import_id=? AND m.old_page=page
                )
                SELECT sum(NOT bookmark AND matched), sum(bookmark AND matched),
                       sum(NOT bookmark AND NOT matched), sum(bookmark AND NOT matched) FROM plan
                """, (rs, i) -> new Impact(rs.getInt(1), rs.getInt(2), rs.getInt(3), rs.getInt(4)),
                chapter, chapter, layout, id);
    }

    // Runs under the chapter write lock, in the same transaction as the content version update.
    void apply(Job job, boolean confirmed) {
        String id = job.id().toString();
        long chapter = job.targetChapterId();
        if (!confirmed && impact(id, chapter, job.pageLayout()).requiresConfirmation()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Review new unmatched reading records");
        }
        jdbc.update("""
                INSERT INTO archived_reading_records(chapter_id,user_id,content_version,kind,page_number,recorded_at)
                SELECT chapter_id,user_id,?,'POSITION',current_page,last_read_at FROM reading_progress
                WHERE chapter_id=? AND current_page>0 AND NOT EXISTS
                    (SELECT 1 FROM import_page_matches WHERE import_id=? AND old_page=current_page)
                """, job.targetVersion(), chapter, id);
        jdbc.update("""
                UPDATE reading_progress SET total_pages=?, current_page=coalesce(
                    (SELECT new_page FROM import_page_matches WHERE import_id=? AND old_page=current_page),0)
                WHERE chapter_id=?
                """, job.newPages(), id, chapter);

        // Temporary negative numbers avoid unique-key collisions when two bookmarks swap places.
        jdbc.update("UPDATE page_bookmarks SET page_number=-page_number WHERE chapter_id=?", chapter);
        jdbc.update("""
                UPDATE page_bookmarks SET page_number=m.new_page FROM import_page_matches m
                WHERE chapter_id=? AND m.import_id=? AND m.old_page=-page_number
                """, chapter, id);
        jdbc.update("""
                INSERT INTO archived_reading_records(chapter_id,user_id,content_version,kind,page_number,label,recorded_at)
                SELECT chapter_id,user_id,?,'BOOKMARK',-page_number,label,created_at FROM page_bookmarks
                WHERE chapter_id=? AND page_number<0
                """, job.targetVersion(), chapter);
        jdbc.update("DELETE FROM page_bookmarks WHERE chapter_id=? AND page_number<0", chapter);
    }
}
