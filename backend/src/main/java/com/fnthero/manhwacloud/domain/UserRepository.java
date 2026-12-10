package com.fnthero.manhwacloud.domain;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;

public interface UserRepository extends JpaRepository<UserEntity, Long> {
    Optional<UserEntity> findByUsername(String username);
    Optional<UserEntity> findByApiKeyHash(String apiKeyHash);
    long countByRole(String role);

    @Transactional
    @Modifying
    @Query("update UserEntity u set u.defaultLibraryView = :view where u.id = :id")
    int updateDefaultLibraryView(long id, String view);
}
