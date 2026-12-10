package com.fnthero.manhwacloud.domain;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ReaderSettingRepository extends JpaRepository<ReaderSettingEntity, Long> {
    Optional<ReaderSettingEntity> findByScopeTypeAndScopeIdAndUserIdAndDeviceKey(
            String scopeType, Long scopeId, Long userId, String deviceKey
    );
}
