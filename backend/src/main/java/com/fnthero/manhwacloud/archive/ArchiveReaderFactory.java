package com.fnthero.manhwacloud.archive;

import java.nio.file.Path;
import java.util.List;
import org.springframework.stereotype.Component;

@Component
public class ArchiveReaderFactory {

    private final List<ArchiveReader> readers;

    public ArchiveReaderFactory(List<ArchiveReader> readers) {
        this.readers = List.copyOf(readers);
    }

    public ArchiveReader getReader(Path archivePath) {
        return readers.stream()
                .filter(reader -> reader.supports(archivePath))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Unsupported archive format: " + archivePath));
    }
}
