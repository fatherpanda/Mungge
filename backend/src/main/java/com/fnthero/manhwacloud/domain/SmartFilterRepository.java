package com.fnthero.manhwacloud.domain;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface SmartFilterRepository extends JpaRepository<SmartFilterEntity, Long> {
    List<SmartFilterEntity> findByUserIdOrderBySortOrderAscIdAsc(Long userId);
    List<SmartFilterEntity> findByUserIdAndPinnedTrueOrderBySortOrderAscIdAsc(Long userId);
    Optional<SmartFilterEntity> findByUserIdAndName(Long userId, String name);
}
