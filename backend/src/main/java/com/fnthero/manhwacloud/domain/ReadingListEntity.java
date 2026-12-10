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
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "reading_lists")
@Getter
@Setter
@NoArgsConstructor
public class ReadingListEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(nullable = false)
    private String name;

    private String description;

    @Column(name = "is_promoted", nullable = false)
    private boolean promoted = false;

    @Column(name = "created_at", nullable = false)
    private String createdAt;

    @Column(name = "updated_at", nullable = false)
    private String updatedAt;

    private static final DateTimeFormatter FIXED_MICROS_INSTANT =
            new DateTimeFormatterBuilder().appendInstant(6).toFormatter();

    /**
     * Formats an {@link Instant} with fixed 6-fractional-digit UTC precision so string and instant orderings match.
     */
    public static String formatTimestamp(Instant instant) {
        return FIXED_MICROS_INSTANT.format(instant);
    }

    @PrePersist
    void prePersist() {
        String now = formatTimestamp(Instant.now());
        if (createdAt == null) {
            createdAt = now;
        }
        if (updatedAt == null || now.compareTo(updatedAt) > 0) {
            updatedAt = now;
        }
    }

    @PreUpdate
    void preUpdate() {
        String now = formatTimestamp(Instant.now());
        if (updatedAt == null || now.compareTo(updatedAt) > 0) {
            updatedAt = now;
        }
    }
}
