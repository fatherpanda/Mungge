package com.fnthero.manhwacloud.ingest;

import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Objects;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
class WatchSourceMarkers {

    private final JdbcTemplate jdbc;

    WatchSourceMarkers(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    boolean hasMarker(Path source) throws IOException {
        var attributes = readAttributes(markerPath(source));
        return attributes != null && attributes.isRegularFile() && attributes.size() == 0;
    }

    void removeMarker(Path source) throws IOException {
        if (hasMarker(source)) {
            Files.deleteIfExists(markerPath(source));
        }
    }

    boolean isUnchangedRestoration(long libraryId, Path source) throws IOException {
        var restoration = findRestoration(libraryId, source);
        if (restoration.isEmpty()) {
            return false;
        }
        var attributes = readAttributes(source);
        if (attributes == null || !attributes.isRegularFile()
                || attributes.size() != restoration.get().fileSize()
                || !attributes.lastModifiedTime().toString().equals(restoration.get().lastModified())) {
            return false;
        }
        removeMarker(source);
        return true;
    }

    // Call only after the incoming file checksum has matched the stored chapter.
    boolean keepRestoredSource(long libraryId, Path source, long chapterId, BasicFileAttributes expected) throws IOException {
        if (!protectsMatchedSource(libraryId, source, chapterId)) {
            return false;
        }
        var attributes = readAttributes(source);
        if (!isSameFile(attributes, expected)) {
            return false;
        }
        jdbc.update("""
                INSERT INTO restored_watch_sources (library_id, source_path, chapter_id, file_size, last_modified)
                VALUES (?, ?, ?, ?, ?)
                ON CONFLICT (library_id, source_path) DO UPDATE SET chapter_id = excluded.chapter_id,
                    file_size = excluded.file_size, last_modified = excluded.last_modified
                """, libraryId, source.toString(), chapterId, attributes.size(), attributes.lastModifiedTime().toString());
        removeMarker(source);
        return true;
    }

    boolean protectsMatchedSource(long libraryId, Path source, long chapterId) throws IOException {
        return hasMarker(source) || findRestoration(libraryId, source)
                .filter(restoration -> restoration.chapterId() == chapterId).isPresent();
    }

    boolean canLeaveMarker(Path source) throws IOException {
        var attributes = readAttributes(markerPath(source));
        return attributes == null || (attributes.isRegularFile() && attributes.size() == 0);
    }

    boolean deleteUploadedSource(Path source, BasicFileAttributes expected) throws IOException {
        if (!isSameFile(readAttributes(source), expected)) {
            return false;
        }
        Path marker = markerPath(source);
        boolean markerCreated = false;
        try {
            Files.createFile(marker);
            markerCreated = true;
        } catch (FileAlreadyExistsException e) {
            if (!hasMarker(source)) {
                throw e;
            }
        }

        boolean deleted = false;
        try {
            if (isSameFile(readAttributes(source), expected)) {
                deleted = Files.deleteIfExists(source);
            }
            return deleted;
        } finally {
            if (markerCreated && !deleted) {
                removeMarker(source);
            }
        }
    }

    private Optional<Restoration> findRestoration(long libraryId, Path source) {
        return jdbc.query("""
                SELECT chapter_id, file_size, last_modified FROM restored_watch_sources
                WHERE library_id = ? AND source_path = ?
                """, (rs, row) -> new Restoration(rs.getLong(1), rs.getLong(2), rs.getString(3)),
                libraryId, source.toString()).stream().findFirst();
    }

    private static BasicFileAttributes readAttributes(Path path) throws IOException {
        try {
            return Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        } catch (NoSuchFileException e) {
            return null;
        }
    }

    private static Path markerPath(Path source) {
        return source.resolveSibling(source.getFileName() + "_");
    }

    private static boolean isSameFile(BasicFileAttributes current, BasicFileAttributes expected) {
        return current != null && current.isRegularFile()
                && current.size() == expected.size()
                && current.lastModifiedTime().equals(expected.lastModifiedTime())
                && Objects.equals(current.fileKey(), expected.fileKey());
    }

    private record Restoration(long chapterId, long fileSize, String lastModified) {}
}
