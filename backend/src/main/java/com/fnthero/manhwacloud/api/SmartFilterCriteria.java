package com.fnthero.manhwacloud.api;

import java.util.List;

/**
 * Search, filter, and sort criteria used by {@code /api/series} and persisted {@code smart_filters}.
 */
public record SmartFilterCriteria(
        Long libraryId,
        String query,
        List<String> statuses,
        List<String> ageRatings,
        List<String> tags,
        String readStatus,
        Boolean cacheOnly,
        String sort,
        String creator
) {
    public SmartFilterCriteria(Long libraryId, String query, List<String> statuses, List<String> ageRatings,
            List<String> tags, String readStatus, Boolean cacheOnly, String sort) {
        this(libraryId, query, statuses, ageRatings, tags, readStatus, cacheOnly, sort, null);
    }

    public static SmartFilterCriteria empty() {
        return new SmartFilterCriteria(null, null, List.of(), List.of(), List.of(), "ALL", false, "recent");
    }
}
