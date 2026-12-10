package com.fnthero.manhwacloud.metadata;

import java.util.List;

public record ComicInfoMetadata(
        String title,
        String series,
        Double number,
        Double volume,
        String writer,
        String penciller,
        String publisher,
        String summary,
        List<String> genres,
        List<String> tags,
        String ageRating,
        Boolean manga,
        Boolean rightToLeft
) {
}
