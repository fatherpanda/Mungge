package com.fnthero.manhwacloud.metadata;

public record ParsedFilename(
        String seriesTitle,
        Double volumeNumber,
        Double chapterNumber,
        String chapterSubtitle,
        String author,
        boolean oneShot
) {
}
