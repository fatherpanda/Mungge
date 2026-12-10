package com.fnthero.manhwacloud.domain;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface CollectionSeriesRepository extends JpaRepository<CollectionSeriesEntity, CollectionSeriesId> {
    List<CollectionSeriesEntity> findByIdCollectionIdOrderBySortOrderAsc(Long collectionId);
}
