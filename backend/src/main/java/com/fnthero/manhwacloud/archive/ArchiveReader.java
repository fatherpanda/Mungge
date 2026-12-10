package com.fnthero.manhwacloud.archive;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

public interface ArchiveReader {

    boolean supports(Path archivePath);

    List<ArchiveEntryInfo> listImageEntries(Path archivePath) throws IOException;

    void extractEntry(Path archivePath, String entryName, OutputStream out) throws IOException;

    Optional<byte[]> readComicInfoXml(Path archivePath) throws IOException;
}
