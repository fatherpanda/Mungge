package com.fnthero.manhwacloud.domain;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface GDriveFolderRepository extends JpaRepository<GDriveFolderEntity, Long> {
    Optional<GDriveFolderEntity> findByRootFolderIdAndLibraryIdAndRelativeDirPath(
            String rootFolderId,
            Long libraryId,
            String relativeDirPath
    );
}
