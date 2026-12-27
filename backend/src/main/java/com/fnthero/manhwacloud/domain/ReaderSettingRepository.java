package com.fnthero.manhwacloud.domain;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ReaderSettingRepository extends JpaRepository<ReaderSettingEntity, Long> {
    @Query("""
            SELECT s FROM ReaderSettingEntity s
            WHERE s.deviceKey='DEFAULT' AND s.firstPageSingle IS NOT NULL AND (
                (s.scopeType='LIBRARY' AND s.userId=0 AND s.scopeId IN :libraries)
                OR (s.scopeType='SERIES' AND s.userId IN (0,:userId) AND s.scopeId IN :series)
                OR (s.scopeType='CHAPTER' AND s.userId IN (0,:userId) AND s.scopeId IN :chapters)
            ) ORDER BY s.userId
            """)
    List<ReaderSettingEntity> firstPageOverrides(Collection<Long> libraries, Collection<Long> series,
            Collection<Long> chapters, long userId);

    Optional<ReaderSettingEntity> findByScopeTypeAndScopeIdAndUserIdAndDeviceKey(
            String scopeType, Long scopeId, Long userId, String deviceKey
    );
}
