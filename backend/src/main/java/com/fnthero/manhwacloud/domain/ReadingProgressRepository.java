package com.fnthero.manhwacloud.domain;

import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ReadingProgressRepository extends JpaRepository<ReadingProgressEntity, ReadingProgressId> {
    List<ReadingProgressEntity> findByIdUserIdOrderByLastReadAtDesc(Long userId);
    List<ReadingProgressEntity> findByIdChapterId(Long chapterId);
    List<ReadingProgressEntity> findByIdUserIdAndIdChapterIdIn(Long userId, Collection<Long> chapterIds);

    @Query(value = """
            SELECT count(*) FROM archived_reading_records
            WHERE user_id=:userId AND chapter_id=:chapterId AND content_version=:version
            """, nativeQuery = true)
    int archivedCount(long userId, long chapterId, long version);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("DELETE FROM ReadingProgressEntity rp WHERE rp.id.userId = :userId AND rp.id.chapterId IN :chapterIds")
    void deleteByUserIdAndChapterIds(@Param("userId") Long userId, @Param("chapterIds") Collection<Long> chapterIds);
}
