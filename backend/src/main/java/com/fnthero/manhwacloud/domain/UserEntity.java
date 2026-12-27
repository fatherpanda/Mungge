package com.fnthero.manhwacloud.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "users")
@Getter
@Setter
@NoArgsConstructor
public class UserEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true)
    private String username;

    @Column(name = "password_hash", nullable = false)
    private String passwordHash;

    @Column(nullable = false)
    private String role = "USER";

    @Column(name = "token_version", nullable = false)
    private int tokenVersion = 0;

    // Credentials rotate independently. Account updates must never restore a revoked hash.
    @Column(name = "api_key_hash", unique = true, updatable = false)
    private String apiKeyHash;

    @Column(name = "mihon_key_hash", unique = true, updatable = false)
    private String mihonKeyHash;

    @Column(name = "koreader_key_hash", unique = true, updatable = false)
    private String koreaderKeyHash;

    @Column(name = "opds_url_last_used", updatable = false)
    private String opdsUrlLastUsed;

    @Column(name = "max_age_rating", nullable = false)
    private String maxAgeRating = "ADULT";

    @Column(name = "library_access_mode", nullable = false, updatable = false)
    private String libraryAccessMode = "SELECTED";

    // Updated independently of account and credential changes by UserRepository.
    @Column(name = "default_library_view", nullable = false, updatable = false)
    private String defaultLibraryView = "grid";

    @Column(name = "created_at", nullable = false)
    private String createdAt;

    @Column(name = "updated_at", nullable = false)
    private String updatedAt;

    @PrePersist
    void prePersist() {
        String now = Instant.now().toString();
        if (createdAt == null) {
            createdAt = now;
        }
        updatedAt = now;
    }

    @PreUpdate
    void preUpdate() {
        updatedAt = Instant.now().toString();
    }
}
