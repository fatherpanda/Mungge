package com.fnthero.manhwacloud.domain;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface UserPermissionRepository extends JpaRepository<UserPermissionEntity, UserPermissionId> {
    List<UserPermissionEntity> findByIdUserId(Long userId);
    boolean existsByIdUserIdAndIdPermission(Long userId, String permission);
    void deleteByIdUserId(Long userId);
}
