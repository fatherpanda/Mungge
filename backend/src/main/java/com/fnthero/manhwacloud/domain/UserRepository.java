package com.fnthero.manhwacloud.domain;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;

public interface UserRepository extends JpaRepository<UserEntity, Long> {
    Optional<UserEntity> findByUsername(String username);
    Optional<UserEntity> findByApiKeyHash(String apiKeyHash);
    Optional<UserEntity> findByMihonKeyHash(String hash);
    long countByRole(String role);

    @Transactional
    @Modifying
    @Query("update UserEntity u set u.apiKeyHash = :hash, u.opdsUrlLastUsed = null where u.id = :id")
    void setOpdsKey(long id, String hash);

    @Transactional
    @Modifying
    @Query("update UserEntity u set u.mihonKeyHash = :hash where u.id = :id")
    void setMihonKey(long id, String hash);

    @Transactional
    @Modifying
    @Query("update UserEntity u set u.koreaderKeyHash = :hash where u.id = :id")
    void setKoreaderKey(long id, String hash);

    @Transactional
    @Modifying
    @Query("update UserEntity u set u.opdsUrlLastUsed = :time where u.id = :id and u.apiKeyHash = :hash")
    void recordUrlAccess(long id, String hash, String time);

    @Transactional
    @Modifying
    @Query("update UserEntity u set u.defaultLibraryView = :view where u.id = :id")
    int updateDefaultLibraryView(long id, String view);
}
