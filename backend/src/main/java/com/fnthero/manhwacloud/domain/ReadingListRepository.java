package com.fnthero.manhwacloud.domain;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ReadingListRepository extends JpaRepository<ReadingListEntity, Long> {
    List<ReadingListEntity> findByUserIdOrderByUpdatedAtDesc(Long userId);
    Optional<ReadingListEntity> findByUserIdAndName(Long userId, String name);
}
