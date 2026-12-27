package com.fnthero.manhwacloud.api;

import com.fnthero.manhwacloud.domain.ChapterEntity;
import com.fnthero.manhwacloud.domain.ChapterRepository;
import com.fnthero.manhwacloud.domain.ReadingListEntity;
import com.fnthero.manhwacloud.domain.ReadingListItemEntity;
import com.fnthero.manhwacloud.domain.ReadingListItemRepository;
import com.fnthero.manhwacloud.domain.ReadingListRepository;
import com.fnthero.manhwacloud.domain.ReadingProgressEntity;
import com.fnthero.manhwacloud.domain.ReadingProgressRepository;
import com.fnthero.manhwacloud.domain.SeriesEntity;
import com.fnthero.manhwacloud.domain.SeriesRepository;
import com.fnthero.manhwacloud.domain.VolumeEntity;
import com.fnthero.manhwacloud.domain.VolumeRepository;
import com.fnthero.manhwacloud.reader.ReaderSettingsResolver;
import com.fnthero.manhwacloud.security.ContentAccessService;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class ReadingListService {

    private static final int IN_CLAUSE_CHUNK_SIZE = 500;

    public record ReadingListSummaryDto(
            long id,
            String name,
            String description,
            int itemCount,
            int completedCount,
            String coverPath,
            String createdAt,
            String updatedAt
    ) {
    }

    public record ReadingListItemDto(
            long itemId,
            int sortOrder,
            ApiDtos.ChapterDto chapter,
            long seriesId,
            String seriesTitle,
            String volumeName,
            ApiDtos.ReadingProgressDto progress
    ) {
    }

    public record ReadingListDetailDto(
            long id,
            String name,
            String description,
            int itemCount,
            int completedCount,
            Long resumeChapterId,
            List<ReadingListItemDto> items,
            String createdAt,
            String updatedAt
    ) {
    }

    private final ReadingListRepository readingListRepository;
    private final ReadingListItemRepository readingListItemRepository;
    private final ReadingProgressBatchService readingProgressBatchService;
    private final ChapterRepository chapterRepository;
    private final SeriesRepository seriesRepository;
    private final VolumeRepository volumeRepository;
    private final ReadingProgressRepository progressRepository;
    private final EntityManager entityManager;
    private final ContentAccessService contentAccessService;
    private final ReaderSettingsResolver settings;

    public ReadingListService(
            ReadingListRepository readingListRepository,
            ReadingListItemRepository readingListItemRepository,
            ReadingProgressBatchService readingProgressBatchService,
            ChapterRepository chapterRepository,
            SeriesRepository seriesRepository,
            VolumeRepository volumeRepository,
            ReadingProgressRepository progressRepository,
            EntityManager entityManager,
            ReaderSettingsResolver settings,
            ContentAccessService contentAccessService
    ) {
        this.readingListRepository = readingListRepository;
        this.readingListItemRepository = readingListItemRepository;
        this.readingProgressBatchService = readingProgressBatchService;
        this.chapterRepository = chapterRepository;
        this.seriesRepository = seriesRepository;
        this.volumeRepository = volumeRepository;
        this.progressRepository = progressRepository;
        this.entityManager = entityManager;
        this.settings = settings;
        this.contentAccessService = contentAccessService;
    }

    @Transactional(readOnly = true)
    public List<ReadingListSummaryDto> listReadingLists(long userId) {
        List<ReadingListEntity> lists = new ArrayList<>(readingListRepository.findByUserIdOrderByUpdatedAtDesc(userId));
        if (lists.isEmpty()) {
            return List.of();
        }
        lists.sort(Comparator
                .comparing(ReadingListService::parseInstantOrMin, Comparator.reverseOrder())
                .thenComparing(ReadingListEntity::getId, Comparator.nullsLast(Comparator.reverseOrder())));
        return buildSummaryDtos(userId, lists);
    }

    @Transactional
    public ReadingListSummaryDto createReadingList(long userId, String rawName, String rawDescription) {
        String name = normalizeRequiredName(rawName);
        String description = normalizeDescription(rawDescription);
        if (readingListRepository.findByUserIdAndName(userId, name).isPresent()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "이미 존재하는 리딩 리스트 이름입니다: " + name);
        }
        ReadingListEntity entity = new ReadingListEntity();
        entity.setUserId(userId);
        entity.setName(name);
        entity.setDescription(description);
        ReadingListEntity saved = readingListRepository.saveAndFlush(entity);
        return new ReadingListSummaryDto(
                saved.getId(),
                saved.getName(),
                saved.getDescription(),
                0,
                0,
                null,
                saved.getCreatedAt(),
                saved.getUpdatedAt()
        );
    }

    @Transactional(readOnly = true)
    public ReadingListDetailDto getReadingListDetail(long userId, long listId) {
        ReadingListEntity list = findOwnedListOrThrow(userId, listId);
        List<ReadingListItemEntity> items = readingListItemRepository.findByReadingListIdOrderBySortOrderAscIdAsc(listId);
        return buildDetailDto(userId, list, items);
    }

    @Transactional
    public ReadingListSummaryDto updateReadingList(long userId, long listId, String rawName, String rawDescription) {
        ReadingListEntity list = findOwnedListOrThrow(userId, listId);
        String name = normalizeRequiredName(rawName);
        String description = normalizeDescription(rawDescription);
        readingListRepository.findByUserIdAndName(userId, name).ifPresent(existing -> {
            if (!Objects.equals(existing.getId(), listId)) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "이미 존재하는 리딩 리스트 이름입니다: " + name);
            }
        });
        list.setName(name);
        list.setDescription(description);
        ReadingListEntity saved = touchReadingList(list);
        return buildSummaryDtos(userId, List.of(saved)).get(0);
    }

    @Transactional
    public void deleteReadingList(long userId, long listId) {
        ReadingListEntity list = findOwnedListOrThrow(userId, listId);
        readingListItemRepository.deleteByReadingListId(listId);
        readingListRepository.delete(list);
    }

    @Transactional
    public ReadingListDetailDto addItems(
            long userId,
            long listId,
            List<Long> chapterIds,
            Long volumeId,
            Long seriesId
    ) {
        ReadingListEntity list = findOwnedListOrThrow(userId, listId);
        ContentAccessService.AccessContext access = contentAccessService.resolveContextByUserId(userId);
        List<Long> candidateChapterIds = resolveCandidateChapterIds(access, chapterIds, volumeId, seriesId);

        List<ReadingListItemEntity> existingItems =
                readingListItemRepository.findByReadingListIdOrderBySortOrderAscIdAsc(listId);
        Set<Long> seenChapterIds = new HashSet<>();
        int maxSortOrder = -1;
        for (ReadingListItemEntity item : existingItems) {
            seenChapterIds.add(item.getChapterId());
            if (item.getSortOrder() > maxSortOrder) {
                maxSortOrder = item.getSortOrder();
            }
        }

        List<ReadingListItemEntity> newItems = new ArrayList<>();
        int nextSortOrder = maxSortOrder + 1;
        for (Long candidateChapterId : candidateChapterIds) {
            if (seenChapterIds.add(candidateChapterId)) {
                ReadingListItemEntity item = new ReadingListItemEntity();
                item.setReadingListId(listId);
                item.setChapterId(candidateChapterId);
                item.setSortOrder(nextSortOrder++);
                newItems.add(item);
            }
        }

        List<ReadingListItemEntity> allItems = new ArrayList<>(existingItems);
        if (!newItems.isEmpty()) {
            allItems.addAll(readingListItemRepository.saveAllAndFlush(newItems));
        }
        ReadingListEntity savedList = touchReadingList(list);
        return buildDetailDto(userId, savedList, allItems);
    }

    @Transactional
    public ReadingListDetailDto reorderItems(long userId, long listId, List<Long> chapterIds) {
        ReadingListEntity list = findOwnedListOrThrow(userId, listId);
        if (chapterIds == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "chapterIds must not be null");
        }

        List<ReadingListItemEntity> existingItems =
                readingListItemRepository.findByReadingListIdOrderBySortOrderAscIdAsc(listId);
        Map<Long, ReadingListItemEntity> remainingByChapterId = new LinkedHashMap<>();
        for (ReadingListItemEntity item : existingItems) {
            remainingByChapterId.put(item.getChapterId(), item);
        }

        List<ReadingListItemEntity> reordered = new ArrayList<>(existingItems.size());
        for (Long chId : chapterIds) {
            if (chId == null) {
                continue;
            }
            ReadingListItemEntity matched = remainingByChapterId.remove(chId);
            if (matched != null) {
                reordered.add(matched);
            }
        }
        reordered.addAll(remainingByChapterId.values());

        for (int i = 0; i < reordered.size(); i++) {
            reordered.get(i).setSortOrder(i);
        }
        if (!reordered.isEmpty()) {
            readingListItemRepository.saveAllAndFlush(reordered);
        }
        ReadingListEntity savedList = touchReadingList(list);
        return buildDetailDto(userId, savedList, reordered);
    }

    @Transactional
    public ReadingListDetailDto removeItem(long userId, long listId, long chapterId) {
        ReadingListEntity list = findOwnedListOrThrow(userId, listId);
        ReadingListItemEntity target = readingListItemRepository
                .findByReadingListIdAndChapterId(listId, chapterId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "Chapter not found in reading list: " + chapterId
                ));

        readingListItemRepository.delete(target);
        readingListItemRepository.flush();

        List<ReadingListItemEntity> remaining =
                readingListItemRepository.findByReadingListIdOrderBySortOrderAscIdAsc(listId);
        for (int i = 0; i < remaining.size(); i++) {
            remaining.get(i).setSortOrder(i);
        }
        if (!remaining.isEmpty()) {
            readingListItemRepository.saveAllAndFlush(remaining);
        }
        ReadingListEntity savedList = touchReadingList(list);
        return buildDetailDto(userId, savedList, remaining);
    }

    private List<Long> resolveCandidateChapterIds(
            ContentAccessService.AccessContext access,
            List<Long> chapterIds,
            Long volumeId,
            Long seriesId
    ) {
        List<Long> candidates = new ArrayList<>();

        if (seriesId != null) {
            SeriesEntity series = seriesRepository.findById(seriesId)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Series not found: " + seriesId));
            if (!access.canAccessSeries(series)) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Access denied to this series");
            }
            for (ChapterEntity ch : readingProgressBatchService.getOrderedSeriesChapters(seriesId)) {
                candidates.add(ch.getId());
            }
        }

        if (volumeId != null) {
            VolumeEntity volume = volumeRepository.findById(volumeId)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Volume not found: " + volumeId));
            if (volume.getSeriesId() != null) {
                SeriesEntity series = seriesRepository.findById(volume.getSeriesId()).orElse(null);
                if (series != null && !access.canAccessSeries(series)) {
                    throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Access denied to this series");
                }
            }
            List<ChapterEntity> volumeChapters = chapterRepository.findByVolumeIdOrderByChapterNumberAsc(volumeId).stream()
                    .sorted(Comparator
                            .comparingDouble((ChapterEntity ch) -> ch.getChapterNumber() != null ? ch.getChapterNumber() : 0.0)
                            .thenComparingLong(ch -> ch.getId() != null ? ch.getId() : 0L))
                    .toList();
            for (ChapterEntity ch : volumeChapters) {
                if (!access.canAccessLibrary(ch.getLibraryId())) {
                    throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Access denied to this chapter");
                }
                candidates.add(ch.getId());
            }
        }

        if (chapterIds != null && !chapterIds.isEmpty()) {
            Set<Long> distinctRequested = new LinkedHashSet<>();
            for (Long chId : chapterIds) {
                if (chId == null) {
                    throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Chapter not found: null");
                }
                distinctRequested.add(chId);
            }
            Map<Long, ChapterEntity> existingChapters = loadChaptersByIds(distinctRequested);
            Set<Long> requestedSeriesIds = new LinkedHashSet<>();
            for (Long requestedId : distinctRequested) {
                ChapterEntity ch = existingChapters.get(requestedId);
                if (ch == null) {
                    throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Chapter not found: " + requestedId);
                }
                if (ch.getSeriesId() != null) {
                    requestedSeriesIds.add(ch.getSeriesId());
                }
            }
            Map<Long, SeriesEntity> requestedSeriesById = loadSeriesByIds(requestedSeriesIds);
            for (Long requestedId : distinctRequested) {
                ChapterEntity ch = existingChapters.get(requestedId);
                if (!canAccessChapter(access, ch, requestedSeriesById.get(ch.getSeriesId()))) {
                    throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Access denied to this chapter");
                }
            }
            candidates.addAll(chapterIds);
        }

        return candidates;
    }

    private static boolean canAccessChapter(
            ContentAccessService.AccessContext access,
            ChapterEntity chapter,
            SeriesEntity series
    ) {
        if (access.admin()) {
            return true;
        }
        if (!access.canAccessLibrary(chapter.getLibraryId())) {
            return false;
        }
        return series == null || access.canAccessSeries(series);
    }

    private List<ReadingListSummaryDto> buildSummaryDtos(long userId, List<ReadingListEntity> lists) {
        List<Long> listIds = lists.stream().map(ReadingListEntity::getId).toList();
        List<ReadingListItemEntity> allItems = loadItemsByReadingListIds(listIds);

        Map<Long, List<ReadingListItemEntity>> itemsByListId = new HashMap<>();
        Set<Long> allChapterIds = new LinkedHashSet<>();
        for (ReadingListItemEntity item : allItems) {
            itemsByListId.computeIfAbsent(item.getReadingListId(), k -> new ArrayList<>()).add(item);
            allChapterIds.add(item.getChapterId());
        }

        Map<Long, ChapterEntity> chaptersById = loadChaptersByIds(allChapterIds);
        Set<Long> seriesIds = new LinkedHashSet<>();
        for (ChapterEntity ch : chaptersById.values()) {
            if (ch.getSeriesId() != null) {
                seriesIds.add(ch.getSeriesId());
            }
        }
        Map<Long, SeriesEntity> seriesById = loadSeriesByIds(seriesIds);
        Map<Long, ReadingProgressEntity> progressByChapterId = loadProgressByChapterIds(userId, allChapterIds);
        ContentAccessService.AccessContext access = contentAccessService.resolveContextByUserId(userId);

        List<ReadingListSummaryDto> summaries = new ArrayList<>(lists.size());
        for (ReadingListEntity list : lists) {
            List<ReadingListItemEntity> listItems = itemsByListId.getOrDefault(list.getId(), List.of());
            int itemCount = 0;
            int completedCount = 0;
            String coverPath = null;
            boolean firstResolved = false;

            for (ReadingListItemEntity item : listItems) {
                ChapterEntity chapter = chaptersById.get(item.getChapterId());
                if (chapter == null) {
                    continue;
                }
                SeriesEntity series = seriesById.get(chapter.getSeriesId());
                if (!canAccessChapter(access, chapter, series)) {
                    continue;
                }
                itemCount++;
                ReadingProgressEntity rp = progressByChapterId.get(chapter.getId());
                if (rp != null && rp.isCompleted()) {
                    completedCount++;
                }
                if (!firstResolved) {
                    firstResolved = true;
                    coverPath = resolveCoverPath(chapter, series);
                }
            }

            summaries.add(new ReadingListSummaryDto(
                    list.getId(),
                    list.getName(),
                    list.getDescription(),
                    itemCount,
                    completedCount,
                    coverPath,
                    list.getCreatedAt(),
                    list.getUpdatedAt()
            ));
        }
        return summaries;
    }

    private ReadingListDetailDto buildDetailDto(
            long userId,
            ReadingListEntity list,
            List<ReadingListItemEntity> rawItems
    ) {
        if (rawItems.isEmpty()) {
            return new ReadingListDetailDto(
                    list.getId(),
                    list.getName(),
                    list.getDescription(),
                    0,
                    0,
                    null,
                    List.of(),
                    list.getCreatedAt(),
                    list.getUpdatedAt()
            );
        }

        Set<Long> chapterIds = new LinkedHashSet<>();
        for (ReadingListItemEntity item : rawItems) {
            chapterIds.add(item.getChapterId());
        }

        Map<Long, ChapterEntity> chaptersById = loadChaptersByIds(chapterIds);
        Set<Long> seriesIds = new LinkedHashSet<>();
        Set<Long> volumeIds = new LinkedHashSet<>();
        for (ChapterEntity ch : chaptersById.values()) {
            if (ch.getSeriesId() != null) {
                seriesIds.add(ch.getSeriesId());
            }
            if (ch.getVolumeId() != null) {
                volumeIds.add(ch.getVolumeId());
            }
        }

        Map<Long, SeriesEntity> seriesById = loadSeriesByIds(seriesIds);
        Map<Long, VolumeEntity> volumesById = loadVolumesByIds(volumeIds);
        Map<Long, Boolean> firstPages = settings.firstPages(chaptersById.values(), userId);
        Map<Long, ReadingProgressEntity> progressByChapterId = loadProgressByChapterIds(userId, chapterIds);
        ContentAccessService.AccessContext access = contentAccessService.resolveContextByUserId(userId);

        List<ReadingListItemDto> itemDtos = new ArrayList<>(rawItems.size());
        int completedCount = 0;
        Long firstIncompleteChapterId = null;

        for (ReadingListItemEntity item : rawItems) {
            ChapterEntity chapter = chaptersById.get(item.getChapterId());
            if (chapter == null) {
                continue;
            }
            SeriesEntity series = seriesById.get(chapter.getSeriesId());
            if (!canAccessChapter(access, chapter, series)) {
                continue;
            }
            ReadingProgressEntity rpEntity = progressByChapterId.get(chapter.getId());
            ApiDtos.ReadingProgressDto progressDto = rpEntity != null
                    ? ApiDtos.ReadingProgressDto.from(rpEntity)
                    : null;
            if (progressDto != null && progressDto.isCompleted()) {
                completedCount++;
            } else if (firstIncompleteChapterId == null) {
                firstIncompleteChapterId = chapter.getId();
            }

            VolumeEntity volume = volumesById.get(chapter.getVolumeId());
            long resolvedSeriesId = series != null
                    ? series.getId()
                    : (chapter.getSeriesId() != null ? chapter.getSeriesId() : 0L);
            String seriesTitle = series != null ? series.getTitle() : "";
            String volumeName = volume != null ? volume.getName() : null;

            itemDtos.add(new ReadingListItemDto(
                    item.getId(),
                    item.getSortOrder(),
                    ApiDtos.ChapterDto.from(chapter, progressDto, null, 0, firstPages.get(chapter.getId())),
                    resolvedSeriesId,
                    seriesTitle,
                    volumeName,
                    progressDto
            ));
        }

        Long resumeChapterId = null;
        if (!itemDtos.isEmpty()) {
            resumeChapterId = firstIncompleteChapterId != null
                    ? firstIncompleteChapterId
                    : itemDtos.get(0).chapter().id();
        }

        return new ReadingListDetailDto(
                list.getId(),
                list.getName(),
                list.getDescription(),
                itemDtos.size(),
                completedCount,
                resumeChapterId,
                itemDtos,
                list.getCreatedAt(),
                list.getUpdatedAt()
        );
    }

    private List<ReadingListItemEntity> loadItemsByReadingListIds(List<Long> listIds) {
        if (listIds.isEmpty()) {
            return List.of();
        }
        List<ReadingListItemEntity> result = new ArrayList<>();
        for (List<Long> chunk : chunkList(listIds)) {
            List<ReadingListItemEntity> batch = entityManager.createQuery(
                            "SELECT i FROM ReadingListItemEntity i "
                                    + "WHERE i.readingListId IN :listIds "
                                    + "ORDER BY i.readingListId ASC, i.sortOrder ASC, i.id ASC",
                            ReadingListItemEntity.class
                    )
                    .setParameter("listIds", chunk)
                    .getResultList();
            result.addAll(batch);
        }
        return result;
    }

    private Map<Long, ChapterEntity> loadChaptersByIds(Collection<Long> chapterIds) {
        if (chapterIds.isEmpty()) {
            return Map.of();
        }
        Map<Long, ChapterEntity> map = new HashMap<>();
        for (List<Long> chunk : chunkList(new ArrayList<>(chapterIds))) {
            for (ChapterEntity ch : chapterRepository.findAllById(chunk)) {
                map.put(ch.getId(), ch);
            }
        }
        return map;
    }

    private Map<Long, SeriesEntity> loadSeriesByIds(Collection<Long> seriesIds) {
        if (seriesIds.isEmpty()) {
            return Map.of();
        }
        Map<Long, SeriesEntity> map = new HashMap<>();
        for (List<Long> chunk : chunkList(new ArrayList<>(seriesIds))) {
            for (SeriesEntity series : seriesRepository.findAllById(chunk)) {
                map.put(series.getId(), series);
            }
        }
        return map;
    }

    private Map<Long, VolumeEntity> loadVolumesByIds(Collection<Long> volumeIds) {
        if (volumeIds.isEmpty()) {
            return Map.of();
        }
        Map<Long, VolumeEntity> map = new HashMap<>();
        for (List<Long> chunk : chunkList(new ArrayList<>(volumeIds))) {
            for (VolumeEntity volume : volumeRepository.findAllById(chunk)) {
                map.put(volume.getId(), volume);
            }
        }
        return map;
    }

    private Map<Long, ReadingProgressEntity> loadProgressByChapterIds(long userId, Collection<Long> chapterIds) {
        if (chapterIds.isEmpty()) {
            return Map.of();
        }
        Map<Long, ReadingProgressEntity> map = new HashMap<>();
        for (List<Long> chunk : chunkList(new ArrayList<>(chapterIds))) {
            for (ReadingProgressEntity rp : progressRepository.findByIdUserIdAndIdChapterIdIn(userId, chunk)) {
                map.put(rp.getId().getChapterId(), rp);
            }
        }
        return map;
    }

    private ReadingListEntity findOwnedListOrThrow(long userId, long listId) {
        ReadingListEntity list = readingListRepository.findById(listId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Reading list not found: " + listId));
        if (!Objects.equals(list.getUserId(), userId)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Not your reading list");
        }
        return list;
    }

    private ReadingListEntity touchReadingList(ReadingListEntity list) {
        String current = list.getUpdatedAt();
        Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        String candidate = ReadingListEntity.formatTimestamp(now);
        if (current != null && candidate.compareTo(current) <= 0) {
            Instant bumped = now.plusNanos(1_000);
            try {
                Instant currentInstant = Instant.parse(current).truncatedTo(ChronoUnit.MICROS);
                if (!currentInstant.isBefore(now)) {
                    bumped = currentInstant.plusNanos(1_000);
                }
            } catch (Exception ignored) {
                // Keep now + 1 microsecond when existing updatedAt cannot be parsed
            }
            candidate = ReadingListEntity.formatTimestamp(bumped);
        }
        list.setUpdatedAt(candidate);
        return readingListRepository.saveAndFlush(list);
    }

    private static String resolveCoverPath(ChapterEntity chapter, SeriesEntity series) {
        if (chapter.getCoverPath() != null && !chapter.getCoverPath().isBlank()) {
            return chapter.getCoverPath();
        }
        if (series != null && series.getCoverPath() != null && !series.getCoverPath().isBlank()) {
            return series.getCoverPath();
        }
        return null;
    }

    private static String normalizeRequiredName(String rawName) {
        if (rawName == null || rawName.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Reading list name must not be blank");
        }
        return rawName.trim();
    }

    private static String normalizeDescription(String rawDescription) {
        return (rawDescription != null && !rawDescription.isBlank()) ? rawDescription.trim() : null;
    }

    private static Instant parseInstantOrMin(ReadingListEntity entity) {
        if (entity.getUpdatedAt() == null || entity.getUpdatedAt().isBlank()) {
            return Instant.MIN;
        }
        try {
            return Instant.parse(entity.getUpdatedAt());
        } catch (Exception ignored) {
            return Instant.MIN;
        }
    }

    private static <T> List<List<T>> chunkList(List<T> items) {
        if (items.size() <= IN_CLAUSE_CHUNK_SIZE) {
            return List.of(items);
        }
        List<List<T>> chunks = new ArrayList<>();
        for (int i = 0; i < items.size(); i += IN_CLAUSE_CHUNK_SIZE) {
            chunks.add(items.subList(i, Math.min(items.size(), i + IN_CLAUSE_CHUNK_SIZE)));
        }
        return chunks;
    }
}
