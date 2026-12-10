package com.fnthero.manhwacloud.domain;

import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface CollectionSeriesRepository extends JpaRepository<CollectionSeriesEntity, CollectionSeriesId> {
    List<CollectionSeriesEntity> findByIdCollectionIdOrderBySortOrderAsc(Long collectionId);
    List<CollectionSeriesEntity> findByIdCollectionIdInOrderBySortOrderAsc(Collection<Long> collectionIds);
}
