package com.fnthero.manhwacloud.domain;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;

public interface ChapterPageRepository extends JpaRepository<ChapterPageEntity, Long> {
    List<ChapterPageEntity> findByChapterIdOrderByPageNumberAsc(Long chapterId);
    Optional<ChapterPageEntity> findByChapterIdAndPageNumber(Long chapterId, int pageNumber);
    void deleteByChapterId(Long chapterId);

    @Transactional
    @Modifying
    @Query("""
            update ChapterPageEntity p set p.width = :width, p.height = :height
            where p.id = :pageId and (p.width <= 0 or p.height <= 0)
            """)
    void setDimensionsIfMissing(long pageId, int width, int height);

    @Transactional
    @Modifying
    @Query("update ChapterPageEntity p set p.thumbnailGenerated = true where p.id = :pageId and p.thumbnailGenerated = false")
    void markThumbnailGenerated(long pageId);

    @Transactional
    @Modifying
    @Query("""
            update ChapterPageEntity p set p.thumbnailGenerated = true
            where p.chapterId = :chapterId and p.id in :pageIds and p.thumbnailGenerated = false
            """)
    void markThumbnailsGenerated(long chapterId, List<Long> pageIds);
}
