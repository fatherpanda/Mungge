package com.fnthero.manhwacloud.domain;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PageBookmarkRepository extends JpaRepository<PageBookmarkEntity, Long> {
    List<PageBookmarkEntity> findByUserIdOrderByCreatedAtDesc(Long userId);
    List<PageBookmarkEntity> findByUserIdAndChapterIdOrderByPageNumberAsc(Long userId, Long chapterId);
    Optional<PageBookmarkEntity> findByUserIdAndChapterIdAndPageNumber(Long userId, Long chapterId, int pageNumber);
}
