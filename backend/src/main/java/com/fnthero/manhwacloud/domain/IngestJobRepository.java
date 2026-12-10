package com.fnthero.manhwacloud.domain;

import java.util.Collection;
import java.util.List;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface IngestJobRepository extends JpaRepository<IngestJobEntity, Long> {
    List<IngestJobEntity> findByStatusIn(Collection<String> statuses);
    List<IngestJobEntity> findByLibraryIdOrderByCreatedAtDesc(Long libraryId);
    List<IngestJobEntity> findByLibraryIdAndOriginalChecksumOrderByIdAsc(Long libraryId, String originalChecksum);
    List<IngestJobEntity> findAllByOrderByCreatedAtDescIdDesc(Pageable pageable);

    @Query(
            value = "SELECT * FROM ingest_jobs ORDER BY created_at DESC, id DESC LIMIT :limit OFFSET :offset",
            nativeQuery = true
    )
    List<IngestJobEntity> findPageOrderByCreatedAtDescIdDesc(@Param("limit") int limit, @Param("offset") long offset);

    @Query("""
            select distinct j.sourcePath from IngestJobEntity j, ChapterEntity c
            where c.seriesId = :seriesId and j.libraryId = c.libraryId
              and j.originalChecksum = c.originalChecksum and j.status = 'DONE'
            """)
    List<String> findSourcePathsForSeries(long seriesId);

    @Query("""
            select c.id as chapterId, j.sourcePath as sourcePath from IngestJobEntity j, ChapterEntity c
            where c.libraryId = :libraryId and j.libraryId = c.libraryId and j.status = 'DONE'
              and j.originalChecksum = c.originalChecksum and j.originalFilename = c.originalFilename
            order by j.id
            """)
    List<ChapterSource> findCompletedChapterSources(long libraryId);

    interface ChapterSource {
        long getChapterId();
        String getSourcePath();
    }
}
