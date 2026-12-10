package com.fnthero.manhwacloud.domain;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface CollectionRepository extends JpaRepository<CollectionEntity, Long> {
    List<CollectionEntity> findByUserIdOrderByIdAsc(Long userId);
    Optional<CollectionEntity> findByUserIdAndName(Long userId, String name);
}
