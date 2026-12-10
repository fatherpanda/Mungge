package com.fnthero.manhwacloud.domain;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface BackupHistoryRepository extends JpaRepository<BackupHistoryEntity, Long> {
    List<BackupHistoryEntity> findAllByOrderByCreatedAtDesc();
}
