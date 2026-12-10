package com.fnthero.manhwacloud.domain;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ReadingListItemRepository extends JpaRepository<ReadingListItemEntity, Long> {
    List<ReadingListItemEntity> findByReadingListIdOrderBySortOrderAscIdAsc(Long readingListId);
    Optional<ReadingListItemEntity> findByReadingListIdAndChapterId(Long readingListId, Long chapterId);
    void deleteByReadingListId(Long readingListId);
}
