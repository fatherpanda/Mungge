package com.fnthero.manhwacloud.domain;

import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface LibraryFolderRepository extends JpaRepository<LibraryFolderEntity, Long> {

    List<LibraryFolderEntity> findByLibraryIdOrderByIdAsc(long libraryId);

    List<LibraryFolderEntity> findByLibraryIdInOrderByIdAsc(Collection<Long> libraryIds);

    void deleteByLibraryId(long libraryId);
}
