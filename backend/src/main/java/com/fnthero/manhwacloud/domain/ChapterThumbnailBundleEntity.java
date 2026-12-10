package com.fnthero.manhwacloud.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity
@Table(name = "chapter_thumbnail_bundles")
@Getter
@NoArgsConstructor
public class ChapterThumbnailBundleEntity {

    @Id
    @Column(name = "chapter_id")
    private Long chapterId;

    @Column(name = "gdrive_file_id", nullable = false)
    private String gdriveFileId;

    @Column(name = "encrypted_name", nullable = false)
    private String encryptedName;

    @Column(name = "key_id", nullable = false)
    private String keyId;

    public ChapterThumbnailBundleEntity(long chapterId, String gdriveFileId, String encryptedName, String keyId) {
        this.chapterId = chapterId;
        this.gdriveFileId = gdriveFileId;
        this.encryptedName = encryptedName;
        this.keyId = keyId;
    }
}
