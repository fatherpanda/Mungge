package com.fnthero.manhwacloud.api;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fnthero.manhwacloud.domain.ChapterEntity;
import com.fnthero.manhwacloud.domain.ChapterRepository;
import com.fnthero.manhwacloud.domain.ReadingProgressEntity;
import com.fnthero.manhwacloud.domain.ReadingProgressRepository;
import com.fnthero.manhwacloud.domain.SeriesEntity;
import com.fnthero.manhwacloud.domain.SeriesRepository;
import com.fnthero.manhwacloud.domain.SmartFilterEntity;
import com.fnthero.manhwacloud.domain.SmartFilterRepository;
import com.fnthero.manhwacloud.metadata.SeriesTagService;
import com.fnthero.manhwacloud.security.ContentAccessService;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * Evaluates smart filter criteria against series/chapter/tag/progress state and manages persisted smart filters.
 */
@Service
public class SmartFilterService {

    private static final Logger log = LoggerFactory.getLogger(SmartFilterService.class);
    public static final int DEFAULT_PAGE_SIZE = 50;
    public static final int MAX_PAGE_SIZE = 500;

    public record PagedSeriesResult(
            List<ApiDtos.SeriesDto> items,
            long totalCount,
            int page,
            int pageSize,
            boolean hasMore
    ) {
    }

    public record SmartFilterDto(
            long id,
            String name,
            SmartFilterCriteria criteria,
            boolean pinned,
            int sortOrder,
            String createdAt,
            String updatedAt
    ) {
    }

    private final SmartFilterRepository smartFilterRepository;
    private final SeriesRepository seriesRepository;
    private final ChapterRepository chapterRepository;
    private final ReadingProgressRepository progressRepository;
    private final SeriesTagService seriesTagService;
    private final ObjectMapper objectMapper;
    private final ContentAccessService contentAccessService;
    private final SmartFilterQueryBuilder smartFilterQueryBuilder;

    public SmartFilterService(
            SmartFilterRepository smartFilterRepository,
            SeriesRepository seriesRepository,
            ChapterRepository chapterRepository,
            ReadingProgressRepository progressRepository,
            SeriesTagService seriesTagService,
            ObjectMapper objectMapper,
            ContentAccessService contentAccessService,
            SmartFilterQueryBuilder smartFilterQueryBuilder
    ) {
        this.smartFilterRepository = smartFilterRepository;
        this.seriesRepository = seriesRepository;
        this.chapterRepository = chapterRepository;
        this.progressRepository = progressRepository;
        this.seriesTagService = seriesTagService;
        this.objectMapper = objectMapper;
        this.contentAccessService = contentAccessService;
        this.smartFilterQueryBuilder = smartFilterQueryBuilder;
    }

    @Transactional(readOnly = true)
    public List<ApiDtos.SeriesDto> evaluate(long userId, SmartFilterCriteria criteria) {
        SmartFilterCriteria normalized = normalizeCriteria(criteria);
        EvaluationContext context = buildEvaluationContext(userId, normalized);
        return evaluate(normalized, context);
    }

    @Transactional(readOnly = true)
    public PagedSeriesResult evaluatePage(
            long userId,
            SmartFilterCriteria criteria,
            Integer page,
            Integer size
    ) {
        SmartFilterCriteria normalized = normalizeCriteria(criteria);
        if (smartFilterQueryBuilder.canPushDown(normalized)) {
            return evaluatePageViaSql(userId, normalized, page, size);
        }
        EvaluationContext context = buildEvaluationContext(userId, normalized);
        List<SeriesEntity> matched = filterAndSort(normalized, context);
        int total = matched.size();

        if (page == null && size == null) {
            return new PagedSeriesResult(toSeriesDtos(matched, context), total, 0, total, false);
        }

        int effectivePage = page != null ? Math.max(0, page) : 0;
        int effectiveSize = size != null
                ? Math.min(MAX_PAGE_SIZE, Math.max(1, size))
                : DEFAULT_PAGE_SIZE;
        long fromIndexLong = (long) effectivePage * effectiveSize;
        int fromIndex = fromIndexLong >= total ? total : (int) fromIndexLong;
        int toIndex = Math.min(total, fromIndex + effectiveSize);
        List<SeriesEntity> slice = fromIndex < toIndex ? matched.subList(fromIndex, toIndex) : List.of();
        boolean hasMore = toIndex < total;
        return new PagedSeriesResult(toSeriesDtos(slice, context), total, effectivePage, effectiveSize, hasMore);
    }

    private PagedSeriesResult evaluatePageViaSql(
            long userId,
            SmartFilterCriteria normalized,
            Integer page,
            Integer size
    ) {
        ContentAccessService.AccessContext access = contentAccessService.resolveContextByUserId(userId);
        long total = smartFilterQueryBuilder.countSeries(userId, access, normalized);

        if (page == null && size == null) {
            if (total == 0) {
                return new PagedSeriesResult(List.of(), 0, 0, 0, false);
            }
            List<SeriesEntity> allMatched = smartFilterQueryBuilder.findSeriesPage(userId, access, normalized, null, null);
            return new PagedSeriesResult(toSeriesDtosFromPage(allMatched), total, 0, (int) total, false);
        }

        int effectivePage = page != null ? Math.max(0, page) : 0;
        int effectiveSize = size != null
                ? Math.min(MAX_PAGE_SIZE, Math.max(1, size))
                : DEFAULT_PAGE_SIZE;
        long offsetLong = (long) effectivePage * effectiveSize;
        if (total == 0 || offsetLong >= total) {
            return new PagedSeriesResult(List.of(), total, effectivePage, effectiveSize, false);
        }

        List<SeriesEntity> slice = smartFilterQueryBuilder.findSeriesPage(
                userId, access, normalized, effectiveSize, (int) offsetLong
        );
        boolean hasMore = offsetLong + slice.size() < total;
        return new PagedSeriesResult(toSeriesDtosFromPage(slice), total, effectivePage, effectiveSize, hasMore);
    }

    private List<ApiDtos.SeriesDto> toSeriesDtosFromPage(List<SeriesEntity> seriesList) {
        if (seriesList.isEmpty()) {
            return List.of();
        }
        List<Long> seriesIds = seriesList.stream().map(SeriesEntity::getId).toList();
        Map<Long, int[]> chapterCountsBySeries = smartFilterQueryBuilder.fetchChapterCountsBySeriesIds(seriesIds);
        Map<Long, List<String>> tagsBySeries = seriesTagService.getTagsBySeriesIds(seriesIds);
        List<ApiDtos.SeriesDto> result = new ArrayList<>(seriesList.size());
        for (SeriesEntity series : seriesList) {
            int[] counts = chapterCountsBySeries.getOrDefault(series.getId(), new int[]{0, 0});
            List<String> tags = tagsBySeries.getOrDefault(series.getId(), List.of());
            result.add(ApiDtos.SeriesDto.from(series, counts[0], counts[1], tags));
        }
        return result;
    }

    @Transactional(readOnly = true)
    public List<ApiDtos.CustomShelfDto> buildPinnedCustomShelves(long userId, int limitPerShelf) {
        if (userId <= 0) {
            return List.of();
        }
        List<SmartFilterEntity> pinnedFilters =
                smartFilterRepository.findByUserIdAndPinnedTrueOrderBySortOrderAscIdAsc(userId);
        if (pinnedFilters.isEmpty()) {
            return List.of();
        }
        EvaluationContext context = buildEvaluationContext(userId);
        return evaluatePinnedFilters(pinnedFilters, limitPerShelf, context);
    }

    @Transactional(readOnly = true)
    public List<ApiDtos.CustomShelfDto> buildPinnedCustomShelves(
            long userId,
            int limitPerShelf,
            List<SeriesEntity> allSeries,
            List<ChapterEntity> allChapters,
            List<ReadingProgressEntity> userProgress
    ) {
        if (userId <= 0) {
            return List.of();
        }
        List<SmartFilterEntity> pinnedFilters =
                smartFilterRepository.findByUserIdAndPinnedTrueOrderBySortOrderAscIdAsc(userId);
        if (pinnedFilters.isEmpty()) {
            return List.of();
        }
        ContentAccessService.AccessContext access = contentAccessService.resolveContextByUserId(userId);
        List<SeriesEntity> accessibleSeries = allSeries == null
                ? List.of()
                : allSeries.stream().filter(access::canAccessSeries).toList();
        EvaluationContext context = buildEvaluationContext(accessibleSeries, allChapters, userProgress);
        return evaluatePinnedFilters(pinnedFilters, limitPerShelf, context);
    }

    private List<ApiDtos.CustomShelfDto> evaluatePinnedFilters(
            List<SmartFilterEntity> pinnedFilters,
            int limitPerShelf,
            EvaluationContext context
    ) {
        List<ApiDtos.CustomShelfDto> shelves = new ArrayList<>();
        for (SmartFilterEntity filter : pinnedFilters) {
            SmartFilterCriteria criteria = parseCriteriaSafe(filter.getFilterJson());
            List<ApiDtos.SeriesDto> fullMatched = evaluate(criteria, context);
            if (!fullMatched.isEmpty()) {
                List<ApiDtos.SeriesDto> items = limitPerShelf > 0
                        ? fullMatched.stream().limit(limitPerShelf).toList()
                        : List.of();
                shelves.add(new ApiDtos.CustomShelfDto(filter.getId(), filter.getName(), fullMatched.size(), items));
            }
        }
        return shelves;
    }

    public SmartFilterCriteria parseCriteriaSafe(String json) {
        if (json == null || json.isBlank()) {
            log.warn("Smart filter criteria JSON is null or blank; falling back to empty criteria");
            return SmartFilterCriteria.empty();
        }
        try {
            SmartFilterCriteria parsed = objectMapper.readValue(json, SmartFilterCriteria.class);
            return normalizeCriteria(parsed);
        } catch (JsonProcessingException e) {
            log.warn("Failed to parse smart filter criteria JSON; falling back to empty criteria: {}", e.getMessage());
            return SmartFilterCriteria.empty();
        }
    }

    @Transactional(readOnly = true)
    public List<SmartFilterDto> listSmartFilters(long userId) {
        return smartFilterRepository.findByUserIdOrderBySortOrderAscIdAsc(userId).stream()
                .map(this::toDto)
                .toList();
    }

    @Transactional(readOnly = true)
    public SmartFilterDto getSmartFilter(long userId, long filterId) {
        return toDto(findOwnedFilterOrThrow(userId, filterId));
    }

    @Transactional
    public SmartFilterDto createSmartFilter(
            long userId,
            String rawName,
            SmartFilterCriteria criteria,
            boolean pinned
    ) {
        String name = normalizeRequiredName(rawName);
        if (smartFilterRepository.findByUserIdAndName(userId, name).isPresent()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "이미 존재하는 스마트 필터 이름입니다: " + name);
        }

        int maxSortOrder = smartFilterRepository.findByUserIdOrderBySortOrderAscIdAsc(userId).stream()
                .mapToInt(SmartFilterEntity::getSortOrder)
                .max()
                .orElse(-1);

        SmartFilterEntity entity = new SmartFilterEntity();
        entity.setUserId(userId);
        entity.setName(name);
        entity.setFilterJson(serializeCriteria(criteria));
        entity.setPinned(pinned);
        entity.setSortOrder(maxSortOrder + 1);
        SmartFilterEntity saved = smartFilterRepository.saveAndFlush(entity);
        return toDto(saved);
    }

    @Transactional
    public SmartFilterDto updateSmartFilter(
            long userId,
            long id,
            String rawName,
            SmartFilterCriteria criteria,
            Boolean pinned,
            Integer sortOrder
    ) {
        SmartFilterEntity entity = findOwnedFilterOrThrow(userId, id);

        if (rawName != null) {
            String name = normalizeRequiredName(rawName);
            smartFilterRepository.findByUserIdAndName(userId, name).ifPresent(existing -> {
                if (!Objects.equals(existing.getId(), id)) {
                    throw new ResponseStatusException(HttpStatus.CONFLICT, "이미 존재하는 스마트 필터 이름입니다: " + name);
                }
            });
            entity.setName(name);
        }
        if (criteria != null) {
            entity.setFilterJson(serializeCriteria(criteria));
        }
        if (pinned != null) {
            entity.setPinned(pinned);
        }
        if (sortOrder != null) {
            entity.setSortOrder(sortOrder);
        }

        SmartFilterEntity saved = smartFilterRepository.saveAndFlush(entity);
        return toDto(saved);
    }

    @Transactional
    public List<SmartFilterDto> reorderSmartFilters(long userId, List<Long> filterIds) {
        if (filterIds == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "filterIds must not be null");
        }

        List<SmartFilterEntity> existing = smartFilterRepository.findByUserIdOrderBySortOrderAscIdAsc(userId);
        Map<Long, SmartFilterEntity> remainingById = new LinkedHashMap<>();
        for (SmartFilterEntity entity : existing) {
            remainingById.put(entity.getId(), entity);
        }

        List<SmartFilterEntity> reordered = new ArrayList<>(existing.size());
        for (Long filterId : filterIds) {
            if (filterId == null) {
                continue;
            }
            SmartFilterEntity matched = remainingById.remove(filterId);
            if (matched != null) {
                reordered.add(matched);
            }
        }
        reordered.addAll(remainingById.values());

        for (int i = 0; i < reordered.size(); i++) {
            reordered.get(i).setSortOrder(i);
        }
        if (!reordered.isEmpty()) {
            smartFilterRepository.saveAllAndFlush(reordered);
        }
        return reordered.stream()
                .map(this::toDto)
                .toList();
    }

    @Transactional
    public void deleteSmartFilter(long userId, long id) {
        SmartFilterEntity entity = findOwnedFilterOrThrow(userId, id);
        smartFilterRepository.delete(entity);
    }

    private EvaluationContext buildEvaluationContext(long userId) {
        return buildEvaluationContext(userId, null);
    }

    private EvaluationContext buildEvaluationContext(long userId, SmartFilterCriteria criteria) {
        ContentAccessService.AccessContext access = contentAccessService.resolveContextByUserId(userId);
        Long libraryId = criteria != null ? criteria.libraryId() : null;
        List<SeriesEntity> candidateSeries = (libraryId != null)
                ? seriesRepository.findByLibraryIdOrderBySortTitleAsc(libraryId)
                : seriesRepository.findAll();
        List<SeriesEntity> allSeries = candidateSeries.stream()
                .filter(access::canAccessSeries)
                .toList();
        if (allSeries.isEmpty()) {
            return EvaluationContext.empty();
        }
        List<ChapterEntity> allChapters = (libraryId != null)
                ? chapterRepository.findByLibraryIdOrderByIdAsc(libraryId)
                : chapterRepository.findAll();
        boolean needsUserProgress = userId > 0 && (criteria == null
                || !"ALL".equalsIgnoreCase(criteria.readStatus())
                || "progress".equalsIgnoreCase(criteria.sort()));
        List<ReadingProgressEntity> userProgress = needsUserProgress
                ? progressRepository.findByIdUserIdOrderByLastReadAtDesc(userId)
                : List.of();
        return buildEvaluationContext(allSeries, allChapters, userProgress);
    }

    private EvaluationContext buildEvaluationContext(
            List<SeriesEntity> allSeries,
            List<ChapterEntity> allChapters,
            List<ReadingProgressEntity> userProgress
    ) {
        if (allSeries == null || allSeries.isEmpty()) {
            return EvaluationContext.empty();
        }

        Map<Long, int[]> chapterCountsBySeries = new HashMap<>();
        Set<Long> cachedSeriesIds = new HashSet<>();
        Map<Long, List<ChapterEntity>> chaptersBySeriesId = new HashMap<>();
        Map<Long, Long> chapterToSeriesId = new HashMap<>();

        if (allChapters != null) {
            for (ChapterEntity ch : allChapters) {
                Long seriesId = ch.getSeriesId();
                if (seriesId == null) {
                    continue;
                }
                int[] counts = chapterCountsBySeries.computeIfAbsent(seriesId, k -> new int[]{0, 0});
                counts[0]++;
                if ("GDRIVE_ENC".equalsIgnoreCase(ch.getStorageType())) {
                    counts[1]++;
                }
                if (ch.isCached()) {
                    cachedSeriesIds.add(seriesId);
                }
                chaptersBySeriesId.computeIfAbsent(seriesId, k -> new ArrayList<>()).add(ch);
                chapterToSeriesId.put(ch.getId(), seriesId);
            }
        }

        List<Long> seriesIds = allSeries.stream().map(SeriesEntity::getId).toList();
        Map<Long, List<String>> tagsBySeries = seriesTagService.getTagsBySeriesIds(seriesIds);

        Map<Long, ReadingProgressEntity> progressByChapterId = new HashMap<>();
        Map<Long, Instant> lastReadBySeries = new HashMap<>();
        if (userProgress != null) {
            for (ReadingProgressEntity p : userProgress) {
                long chapterId = p.getId().getChapterId();
                progressByChapterId.put(chapterId, p);
                Long seriesId = chapterToSeriesId.get(chapterId);
                if (seriesId != null) {
                    Instant lastRead = parseInstantOrMin(p.getLastReadAt());
                    lastReadBySeries.merge(seriesId, lastRead, (a, b) -> a.compareTo(b) >= 0 ? a : b);
                }
            }
        }

        return new EvaluationContext(
                allSeries,
                chapterCountsBySeries,
                cachedSeriesIds,
                chaptersBySeriesId,
                tagsBySeries,
                progressByChapterId,
                lastReadBySeries
        );
    }

    private List<ApiDtos.SeriesDto> evaluate(SmartFilterCriteria rawCriteria, EvaluationContext context) {
        List<SeriesEntity> matched = filterAndSort(rawCriteria, context);
        return toSeriesDtos(matched, context);
    }

    private List<SeriesEntity> filterAndSort(SmartFilterCriteria rawCriteria, EvaluationContext context) {
        if (context.allSeries().isEmpty()) {
            return List.of();
        }
        SmartFilterCriteria criteria = normalizeCriteria(rawCriteria);

        String queryLower = (criteria.query() != null && !criteria.query().isBlank())
                ? criteria.query().trim().toLowerCase(Locale.ROOT)
                : null;
        Set<String> statusesLower = toLowerSet(criteria.statuses());
        Set<String> ageRatingsLower = toLowerSet(criteria.ageRatings());
        Set<String> requestedTagsLower = toLowerSet(criteria.tags());
        String readStatusUpper = criteria.readStatus() != null
                ? criteria.readStatus().trim().toUpperCase(Locale.ROOT)
                : "ALL";
        boolean cacheOnly = Boolean.TRUE.equals(criteria.cacheOnly());
        String creator = criteria.creator() == null ? null : criteria.creator().toLowerCase(Locale.ROOT);

        List<SeriesEntity> matched = new ArrayList<>();
        for (SeriesEntity series : context.allSeries()) {
            if (criteria.libraryId() != null && !Objects.equals(series.getLibraryId(), criteria.libraryId())) {
                continue;
            }

            List<String> seriesTags = context.tagsBySeries().getOrDefault(series.getId(), List.of());
            if (queryLower != null && !matchesQuery(series, seriesTags, queryLower)) {
                continue;
            }
            if (creator != null && !containsIgnoreCase(series.getAuthor(), creator)
                    && !containsIgnoreCase(series.getArtist(), creator)) {
                continue;
            }
            if (!statusesLower.isEmpty() && !matchesEnumFilter(series.getPublicationStatus(), statusesLower)) {
                continue;
            }
            if (!ageRatingsLower.isEmpty() && !matchesEnumFilter(series.getAgeRating(), ageRatingsLower)) {
                continue;
            }
            if (!requestedTagsLower.isEmpty() && !matchesAllTags(seriesTags, requestedTagsLower)) {
                continue;
            }
            if (cacheOnly && !context.cachedSeriesIds().contains(series.getId())) {
                continue;
            }
            if (!"ALL".equals(readStatusUpper) && !matchesReadStatus(
                    context.chaptersBySeriesId().getOrDefault(series.getId(), List.of()),
                    context.progressByChapterId(),
                    readStatusUpper
            )) {
                continue;
            }
            matched.add(series);
        }

        Comparator<SeriesEntity> comparator = buildSortComparator(criteria.sort(), context.lastReadBySeries());
        matched.sort(comparator);
        return matched;
    }

    private List<ApiDtos.SeriesDto> toSeriesDtos(List<SeriesEntity> seriesList, EvaluationContext context) {
        if (seriesList.isEmpty()) {
            return List.of();
        }
        List<ApiDtos.SeriesDto> result = new ArrayList<>(seriesList.size());
        for (SeriesEntity series : seriesList) {
            int[] counts = context.chapterCountsBySeries().getOrDefault(series.getId(), new int[]{0, 0});
            List<String> tags = context.tagsBySeries().getOrDefault(series.getId(), List.of());
            result.add(ApiDtos.SeriesDto.from(series, counts[0], counts[1], tags));
        }
        return result;
    }

    private static Comparator<SeriesEntity> buildSortComparator(String sort, Map<Long, Instant> lastReadBySeries) {
        if ("recent".equalsIgnoreCase(sort)) {
            return Comparator.comparing(
                    (SeriesEntity s) -> parseInstantOrMin(s.getUpdatedAt()),
                    Comparator.reverseOrder()
            ).thenComparing(SeriesEntity::getSortTitle, Comparator.nullsLast(String::compareToIgnoreCase));
        }
        if ("progress".equalsIgnoreCase(sort)) {
            return Comparator.comparing(
                    (SeriesEntity s) -> lastReadBySeries.getOrDefault(s.getId(), Instant.MIN),
                    Comparator.reverseOrder()
            ).thenComparing(SeriesEntity::getSortTitle, Comparator.nullsLast(String::compareToIgnoreCase));
        }
        return Comparator.comparing(
                SeriesEntity::getSortTitle,
                Comparator.nullsLast(String::compareToIgnoreCase)
        );
    }

    static Instant parseInstantOrMin(String timestamp) {
        if (timestamp == null || timestamp.isBlank()) {
            return Instant.MIN;
        }
        try {
            return Instant.parse(timestamp.trim());
        } catch (Exception ignored) {
            return Instant.MIN;
        }
    }

    private static boolean matchesQuery(SeriesEntity series, List<String> seriesTags, String lowerNeedle) {
        if (containsIgnoreCase(series.getTitle(), lowerNeedle)
                || containsIgnoreCase(series.getLocalizedTitle(), lowerNeedle)
                || containsIgnoreCase(series.getAuthor(), lowerNeedle)
                || containsIgnoreCase(series.getArtist(), lowerNeedle)
                || containsIgnoreCase(series.getPublisher(), lowerNeedle)) {
            return true;
        }
        for (String tag : seriesTags) {
            if (containsIgnoreCase(tag, lowerNeedle)) {
                return true;
            }
        }
        return false;
    }

    private static boolean matchesEnumFilter(String value, Set<String> allowedLower) {
        return value != null && allowedLower.contains(value.trim().toLowerCase(Locale.ROOT));
    }

    private static boolean matchesAllTags(List<String> seriesTags, Set<String> requestedTagsLower) {
        if (seriesTags.isEmpty()) {
            return false;
        }
        Set<String> seriesTagsLower = new HashSet<>(seriesTags.size());
        for (String tag : seriesTags) {
            if (tag != null) {
                seriesTagsLower.add(tag.trim().toLowerCase(Locale.ROOT));
            }
        }
        return seriesTagsLower.containsAll(requestedTagsLower);
    }

    private static boolean matchesReadStatus(
            List<ChapterEntity> chapters,
            Map<Long, ReadingProgressEntity> progressByChapterId,
            String readStatusUpper
    ) {
        int startedOrCompletedCount = 0;
        int completedCount = 0;
        for (ChapterEntity ch : chapters) {
            ReadingProgressEntity p = progressByChapterId.get(ch.getId());
            if (p != null) {
                if (p.isCompleted() || p.getCurrentPage() > 1) {
                    startedOrCompletedCount++;
                }
                if (p.isCompleted()) {
                    completedCount++;
                }
            }
        }
        boolean allCompleted = !chapters.isEmpty() && completedCount == chapters.size();
        return switch (readStatusUpper) {
            case "UNREAD" -> startedOrCompletedCount == 0;
            case "COMPLETED" -> allCompleted;
            case "READING" -> startedOrCompletedCount > 0 && !allCompleted;
            default -> true;
        };
    }

    private SmartFilterEntity findOwnedFilterOrThrow(long userId, long filterId) {
        SmartFilterEntity entity = smartFilterRepository.findById(filterId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "Smart filter not found: " + filterId
                ));
        if (!Objects.equals(entity.getUserId(), userId)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Not your smart filter");
        }
        return entity;
    }

    private SmartFilterDto toDto(SmartFilterEntity entity) {
        return new SmartFilterDto(
                entity.getId(),
                entity.getName(),
                parseCriteriaSafe(entity.getFilterJson()),
                entity.isPinned(),
                entity.getSortOrder(),
                entity.getCreatedAt(),
                entity.getUpdatedAt()
        );
    }

    private String serializeCriteria(SmartFilterCriteria criteria) {
        try {
            return objectMapper.writeValueAsString(normalizeCriteria(criteria));
        } catch (JsonProcessingException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid smart filter criteria", e);
        }
    }

    private static SmartFilterCriteria normalizeCriteria(SmartFilterCriteria raw) {
        if (raw == null) {
            return SmartFilterCriteria.empty();
        }
        String query = (raw.query() != null && !raw.query().isBlank()) ? raw.query().trim() : null;
        List<String> statuses = cleanStringList(raw.statuses());
        List<String> ageRatings = cleanStringList(raw.ageRatings());
        List<String> tags = cleanStringList(raw.tags());
        String readStatus = (raw.readStatus() != null && !raw.readStatus().isBlank())
                ? raw.readStatus().trim().toUpperCase(Locale.ROOT)
                : "ALL";
        Boolean cacheOnly = raw.cacheOnly() != null ? raw.cacheOnly() : Boolean.FALSE;
        String sort = (raw.sort() != null && !raw.sort().isBlank()) ? raw.sort().trim() : "recent";
        return new SmartFilterCriteria(
                raw.libraryId(),
                query,
                statuses,
                ageRatings,
                tags,
                readStatus,
                cacheOnly,
                sort,
                raw.creator() == null || raw.creator().isBlank() ? null : raw.creator().strip()
        );
    }

    private static List<String> cleanStringList(List<String> values) {
        if (values == null || values.isEmpty()) {
            return List.of();
        }
        List<String> cleaned = new ArrayList<>(values.size());
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                cleaned.add(value.trim());
            }
        }
        return cleaned.isEmpty() ? List.of() : List.copyOf(cleaned);
    }

    private static Set<String> toLowerSet(List<String> values) {
        if (values == null || values.isEmpty()) {
            return Set.of();
        }
        Set<String> set = new LinkedHashSet<>(values.size());
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                set.add(value.trim().toLowerCase(Locale.ROOT));
            }
        }
        return set;
    }

    private static boolean containsIgnoreCase(String value, String lowerNeedle) {
        return value != null && value.toLowerCase(Locale.ROOT).contains(lowerNeedle);
    }

    private static String normalizeRequiredName(String rawName) {
        if (rawName == null || rawName.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Smart filter name must not be blank");
        }
        return rawName.trim();
    }

    private record EvaluationContext(
            List<SeriesEntity> allSeries,
            Map<Long, int[]> chapterCountsBySeries,
            Set<Long> cachedSeriesIds,
            Map<Long, List<ChapterEntity>> chaptersBySeriesId,
            Map<Long, List<String>> tagsBySeries,
            Map<Long, ReadingProgressEntity> progressByChapterId,
            Map<Long, Instant> lastReadBySeries
    ) {
        private static EvaluationContext empty() {
            return new EvaluationContext(List.of(), Map.of(), Set.of(), Map.of(), Map.of(), Map.of(), Map.of());
        }
    }
}
