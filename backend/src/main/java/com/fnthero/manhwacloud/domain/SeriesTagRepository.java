package com.fnthero.manhwacloud.domain;

import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface SeriesTagRepository extends JpaRepository<SeriesTagEntity, SeriesTagId> {
    List<SeriesTagEntity> findByIdSeriesId(Long seriesId);
    List<SeriesTagEntity> findByIdSeriesIdIn(Collection<Long> seriesIds);
    void deleteByIdSeriesId(Long seriesId);
}
