package com.fnthero.manhwacloud.domain;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;

public interface SeriesRepository extends JpaRepository<SeriesEntity, Long> {
    List<SeriesEntity> findByLibraryIdOrderBySortTitleAsc(Long libraryId);
    Optional<SeriesEntity> findByLibraryIdAndTitleIgnoreCaseAndWebtoonFolderPathIsNull(Long libraryId, String title);
    Optional<SeriesEntity> findFirstByLibraryIdAndSourceTitleIgnoreCaseAndWebtoonFolderPathIsNullOrderByIdAsc(
            Long libraryId, String sourceTitle);
    Optional<SeriesEntity> findFirstByLibraryIdAndTitleIgnoreCaseAndSourceTitleIsNullAndWebtoonFolderPathIsNullOrderByIdAsc(
            Long libraryId, String title);
    Optional<SeriesEntity> findByLibraryIdAndWebtoonFolderPath(Long libraryId, String webtoonFolderPath);
    long countByLibraryId(Long libraryId);

    @Query("select s.libraryId as libraryId, count(s) as count from SeriesEntity s group by s.libraryId")
    List<LibrarySeriesCount> countSeriesGroupedByLibraryId();

    interface LibrarySeriesCount {
        Long getLibraryId();
        long getCount();
    }

    @Transactional
    @Modifying
    @Query("update SeriesEntity s set s.coverPath = :coverPath, s.updatedAt = :updatedAt where s.id = :id and s.coverLocked = false")
    void updateCoverIfUnlocked(long id, String coverPath, String updatedAt);
}
