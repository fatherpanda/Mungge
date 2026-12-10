package com.fnthero.manhwacloud.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "chapter_cover_files")
@Getter
@Setter
@NoArgsConstructor
public class ChapterCoverFileEntity {

    @Id
    @Column(name = "chapter_id")
    private Long chapterId;

    @Column(nullable = false)
    private String suffix;

    @Column(nullable = false)
    private String checksum;

    @Column(name = "local_path", nullable = false)
    private String localPath;

    @Column(name = "thumbnail_path", nullable = false)
    private String thumbnailPath;

    @Column(name = "gdrive_file_id")
    private String gdriveFileId;

    @Column(name = "encrypted_name")
    private String encryptedName;

    @Column(name = "key_id")
    private String keyId;

    @Column(name = "remote_checksum")
    private String remoteChecksum;
}
