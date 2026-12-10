package com.fnthero.manhwacloud.domain;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface OAuthTokenRepository extends JpaRepository<OAuthTokenEntity, Long> {
    Optional<OAuthTokenEntity> findByProvider(String provider);
}
