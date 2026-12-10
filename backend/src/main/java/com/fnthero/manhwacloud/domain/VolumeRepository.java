package com.fnthero.manhwacloud.domain;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface VolumeRepository extends JpaRepository<VolumeEntity, Long> {
    List<VolumeEntity> findBySeriesIdOrderByVolumeNumberAsc(Long seriesId);
    Optional<VolumeEntity> findBySeriesIdAndVolumeNumber(Long seriesId, Double volumeNumber);
}
