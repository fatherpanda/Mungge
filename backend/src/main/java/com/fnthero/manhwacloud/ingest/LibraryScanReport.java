package com.fnthero.manhwacloud.ingest;

import java.util.List;

public record LibraryScanReport(
        long libraryId,
        int processedCount,
        long newSeriesCount,
        List<Registration> registered,
        List<FileResult> duplicates,
        List<FileResult> failures
) {
    public record Registration(
            String fileName, String sourcePath, long seriesId, String seriesTitle,
            long chapterId, String chapterTitle, boolean newSeries
    ) {}

    public record FileResult(String fileName, String sourcePath, String reason) {}
}
