package com.fnthero.manhwacloud.security;

import com.fnthero.manhwacloud.domain.ChapterEntity;
import com.fnthero.manhwacloud.domain.ChapterRepository;
import com.fnthero.manhwacloud.domain.SeriesEntity;
import com.fnthero.manhwacloud.domain.SeriesRepository;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/**
 * Enforces common content access policies across controllers and services:
 * <ul>
 *   <li>ADMIN users bypass all library and age-rating restrictions.</li>
 *   <li>USER accounts are restricted by {@code max_age_rating} using the order
 *       {@code EVERYONE < TEEN < MATURE < ADULT}. {@code UNKNOWN} / null / blank series ratings are allowed.</li>
 *   <li>USER accounts with explicit rows in {@code user_library_access} may only access those libraries.
 *       If a user has NO rows in {@code user_library_access}, all libraries are allowed to maintain
 *       compatibility with existing behavior and tests.</li>
 * </ul>
 */
@Service
public class ContentAccessService {

    private static final int RANK_EVERYONE = 0;
    private static final int RANK_TEEN = 1;
    private static final int RANK_MATURE = 2;
    private static final int RANK_ADULT = 3;

    private final JdbcTemplate jdbcTemplate;
    private final UserAuthCache userAuthCache;
    private final SeriesRepository seriesRepository;
    private final ChapterRepository chapterRepository;

    public ContentAccessService(
            JdbcTemplate jdbcTemplate,
            UserAuthCache userAuthCache,
            SeriesRepository seriesRepository,
            ChapterRepository chapterRepository
    ) {
        this.jdbcTemplate = jdbcTemplate;
        this.userAuthCache = userAuthCache;
        this.seriesRepository = seriesRepository;
        this.chapterRepository = chapterRepository;
    }

    public AccessContext resolveContext(Authentication authentication) {
        if (authentication != null && authentication.getPrincipal() instanceof AuthenticatedUser user) {
            return resolveContext(user);
        }
        return AccessContext.unrestricted();
    }

    public AccessContext resolveContext(AuthenticatedUser user) {
        if (user == null || user.isAdmin()) {
            return AccessContext.unrestricted();
        }
        return buildUserContext(user.userId(), user.maxAgeRating());
    }

    public AccessContext resolveContextByUserId(long userId) {
        if (userId <= 0) {
            return AccessContext.unrestricted();
        }
        return userAuthCache.get(userId)
                .map(user -> user.isAdmin()
                        ? AccessContext.unrestricted()
                        : buildUserContext(user.userId(), user.maxAgeRating()))
                .orElseGet(AccessContext::unrestricted);
    }

    public void assertCanAccessSeries(Authentication authentication, SeriesEntity series) {
        if (series == null) {
            return;
        }
        if (!resolveContext(authentication).canAccessSeries(series)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Access denied to this series");
        }
    }

    public SeriesEntity requireAccessibleSeries(Authentication authentication, long seriesId) {
        SeriesEntity series = seriesRepository.findById(seriesId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Series not found: " + seriesId));
        assertCanAccessSeries(authentication, series);
        return series;
    }

    public void assertCanAccessChapter(Authentication authentication, ChapterEntity chapter) {
        if (chapter == null) {
            return;
        }
        AccessContext context = resolveContext(authentication);
        if (context.admin()) {
            return;
        }
        if (!context.canAccessLibrary(chapter.getLibraryId())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Access denied to this chapter");
        }
        if (chapter.getSeriesId() != null) {
            seriesRepository.findById(chapter.getSeriesId()).ifPresent(series -> {
                if (!context.canAccessSeries(series)) {
                    throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Access denied to this chapter");
                }
            });
        }
    }

    public ChapterEntity requireAccessibleChapter(Authentication authentication, long chapterId) {
        ChapterEntity chapter = chapterRepository.findById(chapterId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Chapter not found: " + chapterId));
        assertCanAccessChapter(authentication, chapter);
        return chapter;
    }

    public void assertCanAccessThumbnailPath(Authentication authentication, String segment1, String relativeCoverPath) {
        AccessContext context = resolveContext(authentication);
        if (context.admin()) {
            return;
        }
        if (segment1 != null && segment1.startsWith("lib-")) {
            String idPart = segment1.substring(4);
            if (!idPart.isEmpty() && idPart.chars().allMatch(Character::isDigit)) {
                long libraryId = Long.parseLong(idPart);
                if (!context.canAccessLibrary(libraryId)) {
                    throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Access denied to this thumbnail");
                }
            }
        }
        if (relativeCoverPath != null && !relativeCoverPath.isBlank()) {
            List<SeriesAccessRow> rows = jdbcTemplate.query(
                    """
                    SELECT library_id, age_rating FROM series WHERE cover_path = ?
                    UNION ALL
                    SELECT s.library_id, s.age_rating FROM chapters c
                    JOIN series s ON c.series_id = s.id
                    WHERE c.cover_path = ?
                    LIMIT 1
                    """,
                    (rs, rowNum) -> new SeriesAccessRow(rs.getLong("library_id"), rs.getString("age_rating")),
                    relativeCoverPath,
                    relativeCoverPath
            );
            if (!rows.isEmpty()) {
                SeriesAccessRow row = rows.get(0);
                if (!context.canAccessLibrary(row.libraryId()) || !context.canAccessAgeRating(row.ageRating())) {
                    throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Access denied to this thumbnail");
                }
            }
        }
    }

    private AccessContext buildUserContext(long userId, String maxAgeRating) {
        int maxRank = parseMaxAgeRank(maxAgeRating);
        List<Long> rows = jdbcTemplate.queryForList(
                "SELECT library_id FROM user_library_access WHERE user_id = ?",
                Long.class,
                userId
        );
        // If no explicit user_library_access rows exist for this user, allow all libraries
        // to preserve backward compatibility with existing deployments and tests.
        Set<Long> allowedLibraries = rows.isEmpty() ? Set.of() : Set.copyOf(new HashSet<>(rows));
        return new AccessContext(false, maxRank, allowedLibraries);
    }

    static int parseMaxAgeRank(String maxAgeRating) {
        Integer rank = parseAgeRatingRankOrNull(maxAgeRating);
        return rank != null ? rank : RANK_ADULT;
    }

    static Integer parseAgeRatingRankOrNull(String ageRating) {
        if (ageRating == null || ageRating.isBlank()) {
            return null;
        }
        return switch (ageRating.trim().toUpperCase(Locale.ROOT)) {
            case "EVERYONE" -> RANK_EVERYONE;
            case "TEEN" -> RANK_TEEN;
            case "MATURE" -> RANK_MATURE;
            case "ADULT" -> RANK_ADULT;
            default -> null; // UNKNOWN or unrecognized ratings are allowed
        };
    }

    private record SeriesAccessRow(long libraryId, String ageRating) {
    }

    public record AccessContext(
            boolean admin,
            int maxAgeRank,
            Set<Long> allowedLibraryIds
    ) {
        public static AccessContext unrestricted() {
            return new AccessContext(true, RANK_ADULT, Set.of());
        }

        public boolean canAccessLibrary(Long libraryId) {
            if (admin || allowedLibraryIds.isEmpty()) {
                return true;
            }
            return libraryId != null && allowedLibraryIds.contains(libraryId);
        }

        public boolean canAccessAgeRating(String ageRating) {
            if (admin) {
                return true;
            }
            Integer rank = parseAgeRatingRankOrNull(ageRating);
            return rank == null || rank <= maxAgeRank;
        }

        public boolean canAccessSeries(SeriesEntity series) {
            if (series == null) {
                return false;
            }
            return canAccessLibrary(series.getLibraryId()) && canAccessAgeRating(series.getAgeRating());
        }
    }
}
