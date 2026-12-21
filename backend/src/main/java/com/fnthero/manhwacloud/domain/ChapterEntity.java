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
@Table(name = "chapters")
@Getter
@Setter
@NoArgsConstructor
public class ChapterEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "library_id", nullable = false)
    private Long libraryId;

    @Column(name = "volume_id", nullable = false)
    private Long volumeId;

    @Column(name = "series_id", nullable = false)
    private Long seriesId;

    @Column(name = "chapter_number", nullable = false)
    private Double chapterNumber = 0.0;

    @Column(nullable = false)
    private String title;

    @Column(name = "total_pages", nullable = false)
    private int totalPages = 0;

    @Column(name = "file_size", nullable = false)
    private long fileSize = 0L;

    @Column(name = "file_format", nullable = false)
    private String fileFormat;

    @Column(name = "storage_type", nullable = false)
    private String storageType = "LOCAL";

    @Column(name = "local_path")
    private String localPath;

    @Column(name = "gdrive_file_id")
    private String gdriveFileId;

    @Column(name = "encrypted_name")
    private String encryptedName;

    @Column(name = "key_id")
    private String keyId;

    @Column(name = "original_filename", nullable = false)
    private String originalFilename;

    @Column(name = "content_version", nullable = false)
    private long contentVersion = 1;

    @Column(name = "manually_placed", nullable = false)
    private boolean manuallyPlaced;

    @Column(name = "original_checksum", nullable = false)
    private String originalChecksum;

    @Column(name = "koreader_hash")
    private String koreaderHash;

    @Column(name = "is_cached", nullable = false)
    private boolean cached = false;

    @Column(name = "is_pinned", nullable = false)
    private boolean pinned = false;

    @Column(name = "cached_at")
    private String cachedAt;

    @Column(name = "last_accessed_at")
    private String lastAccessedAt;

    @Column(name = "cover_path")
    private String coverPath;

    @Column(name = "cover_locked", nullable = false)
    private boolean coverLocked;

    @Column(name = "title_locked", nullable = false)
    private boolean titleLocked;

    @Column(name = "sort_order_locked", nullable = false)
    private boolean sortOrderLocked;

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
