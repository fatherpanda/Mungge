package com.fnthero.manhwacloud.domain;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ChapterRepository extends JpaRepository<ChapterEntity, Long> {
    boolean existsByLibraryIdAndOriginalChecksum(Long libraryId, String originalChecksum);
    boolean existsByLibraryIdAndLocalPath(Long libraryId, String localPath);
    Optional<ChapterEntity> findByLibraryIdAndOriginalChecksum(Long libraryId, String originalChecksum);
    Optional<ChapterEntity> findByKoreaderHash(String koreaderHash);
    Optional<ChapterEntity> findFirstByOriginalChecksum(String originalChecksum);
    List<ChapterEntity> findByLibraryIdOrderByIdAsc(Long libraryId);
    List<ChapterEntity> findBySeriesIdOrderByChapterNumberAsc(Long seriesId);
    boolean existsByVolumeIdAndChapterNumber(Long volumeId, Double chapterNumber);
    boolean existsByVolumeIdAndChapterNumberAndManuallyPlacedTrue(Long volumeId, Double chapterNumber);
    List<ChapterEntity> findByVolumeIdOrderByChapterNumberAsc(Long volumeId);
    List<ChapterEntity> findByCachedTrueOrderByLastAccessedAtAsc();
    List<ChapterEntity> findByCachedTrueAndPinnedFalseOrderByLastAccessedAtAsc();
    List<ChapterEntity> findByStorageTypeIgnoreCase(String storageType);
    long countByStorageTypeIgnoreCase(String storageType);
}
