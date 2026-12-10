package com.fnthero.manhwacloud.domain;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface WantToReadRepository extends JpaRepository<WantToReadEntity, WantToReadId> {
    List<WantToReadEntity> findByIdUserIdOrderByCreatedAtDesc(Long userId);
}
