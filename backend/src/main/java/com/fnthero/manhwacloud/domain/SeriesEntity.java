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
@Table(name = "series")
@Getter
@Setter
@NoArgsConstructor
public class SeriesEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "library_id", nullable = false)
    private Long libraryId;

    @Column(nullable = false)
    private String title;

    @Column(name = "source_title")
    private String sourceTitle;

    @Column(name = "title_locked", nullable = false)
    private boolean titleLocked;

    @Column(name = "cover_locked", nullable = false)
    private boolean coverLocked;

    @Column(name = "sort_title", nullable = false)
    private String sortTitle;

    @Column(name = "localized_title")
    private String localizedTitle;

    @Column(name = "webtoon_folder_path")
    private String webtoonFolderPath;

    private String summary;
    private String author;
    private String artist;
    private String publisher;

    @Column(name = "publication_status", nullable = false)
    private String publicationStatus = "ONGOING";

    @Column(name = "age_rating", nullable = false)
    private String ageRating = "EVERYONE";

    @Column(name = "cover_path")
    private String coverPath;

    @Column(name = "total_pages", nullable = false)
    private int totalPages = 0;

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
