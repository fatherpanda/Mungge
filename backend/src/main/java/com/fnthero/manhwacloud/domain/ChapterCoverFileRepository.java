package com.fnthero.manhwacloud.domain;

import java.util.Set;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface ChapterCoverFileRepository extends JpaRepository<ChapterCoverFileEntity, Long> {

    @Query("""
            select f.chapterId from ChapterCoverFileEntity f, ChapterEntity c
            where f.chapterId = c.id and c.libraryId = :libraryId
              and (f.gdriveFileId is null or f.remoteChecksum is null or f.remoteChecksum <> f.checksum)
            """)
    Set<Long> findPendingChapterIdsInLibrary(long libraryId);
}
