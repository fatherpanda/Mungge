package com.fnthero.manhwacloud.domain;

import jakarta.persistence.Column;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "reading_progress")
@Getter
@Setter
@NoArgsConstructor
public class ReadingProgressEntity {

    @EmbeddedId
    private ReadingProgressId id;

    @Column(name = "current_page", nullable = false)
    private int currentPage = 0;

    @Column(name = "total_pages", nullable = false)
    private int totalPages = 0;

    @Column(name = "is_completed", nullable = false)
    private boolean completed = false;

    @Column(name = "completed_at")
    private String completedAt;

    @Column(name = "last_read_at", nullable = false)
    private String lastReadAt;

    @PrePersist
    @PreUpdate
    void touchLastReadAt() {
        if (lastReadAt == null) {
            lastReadAt = Instant.now().toString();
        }
    }
}
