package com.fnthero.manhwacloud.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "gdrive_folders")
@Getter
@Setter
@NoArgsConstructor
public class GDriveFolderEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "root_folder_id", nullable = false)
    private String rootFolderId;

    @Column(name = "library_id", nullable = false)
    private Long libraryId;

    @Column(name = "relative_dir_path", nullable = false)
    private String relativeDirPath;

    @Column(name = "encrypted_folder_name", nullable = false)
    private String encryptedFolderName;

    @Column(name = "gdrive_folder_id", nullable = false)
    private String gdriveFolderId;

    @Column(name = "created_at", nullable = false)
    private String createdAt;

    @PrePersist
    void prePersist() {
        if (createdAt == null) {
            createdAt = Instant.now().toString();
        }
    }
}
