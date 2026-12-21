package com.fnthero.manhwacloud.api;

import com.fnthero.manhwacloud.domain.ChapterEntity;
import com.fnthero.manhwacloud.domain.ChapterRepository;
import com.fnthero.manhwacloud.domain.ReadingProgressEntity;
import com.fnthero.manhwacloud.domain.ReadingProgressId;
import com.fnthero.manhwacloud.domain.ReadingProgressRepository;
import com.fnthero.manhwacloud.domain.SeriesEntity;
import com.fnthero.manhwacloud.domain.SeriesRepository;
import com.fnthero.manhwacloud.domain.VolumeEntity;
import com.fnthero.manhwacloud.domain.VolumeRepository;
import com.fnthero.manhwacloud.security.ContentAccessService;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class ReadingProgressBatchService {

    private static final DateTimeFormatter FIXED_MICROS_INSTANT =
            new DateTimeFormatterBuilder().appendInstant(6).toFormatter();

    public record BatchReadResponse(int updatedCount, long seriesId) {
    }

    public record OnDeckCandidate(ChapterEntity chapter, ReadingProgressEntity progress) {
    }

    private final ReadingProgressRepository progressRepository;
    private final ChapterRepository chapterRepository;
    private final VolumeRepository volumeRepository;
    private final SeriesRepository seriesRepository;
    private final ContentAccessService contentAccessService;

    public ReadingProgressBatchService(
            ReadingProgressRepository progressRepository,
            ChapterRepository chapterRepository,
            VolumeRepository volumeRepository,
            SeriesRepository seriesRepository,
            ContentAccessService contentAccessService
    ) {
        this.progressRepository = progressRepository;
        this.chapterRepository = chapterRepository;
        this.volumeRepository = volumeRepository;
        this.seriesRepository = seriesRepository;
        this.contentAccessService = contentAccessService;
    }

    @Transactional(readOnly = true)
    public List<ChapterEntity> getOrderedSeriesChapters(long seriesId) {
        List<ChapterEntity> chapters = chapterRepository.findBySeriesIdOrderByChapterNumberAsc(seriesId);
        if (chapters.isEmpty()) {
            return List.of();
        }
        Map<Long, Double> volumeNumbers = new HashMap<>();
        for (VolumeEntity vol : volumeRepository.findBySeriesIdOrderByVolumeNumberAsc(seriesId)) {
            volumeNumbers.put(vol.getId(), vol.getVolumeNumber() != null ? vol.getVolumeNumber() : 0.0);
        }
        Comparator<ChapterEntity> orderComparator = Comparator
                .comparingDouble((ChapterEntity ch) -> volumeNumbers.getOrDefault(ch.getVolumeId(), 0.0))
                .thenComparingDouble(ch -> ch.getChapterNumber() != null ? ch.getChapterNumber() : 0.0)
                .thenComparingLong(ch -> ch.getId() != null ? ch.getId() : 0L);
        return chapters.stream()
                .sorted(orderComparator)
                .toList();
    }

    @Transactional
    public BatchReadResponse markChapterRead(long userId, long chapterId) {
        ChapterEntity chapter = findChapterOrThrow(chapterId);
        assertCanAccessChapter(userId, chapter);
        return markChaptersReadInternal(userId, chapter.getSeriesId(), List.of(chapter));
    }

    @Transactional
    public BatchReadResponse markChapterUnread(long userId, long chapterId) {
        ChapterEntity chapter = findChapterOrThrow(chapterId);
        assertCanAccessChapter(userId, chapter);
        return markChaptersUnreadInternal(userId, chapter.getSeriesId(), List.of(chapter));
    }

    @Transactional
    public BatchReadResponse markPreviousChaptersRead(long userId, long chapterId) {
        ChapterEntity anchor = findChapterOrThrow(chapterId);
        assertCanAccessChapter(userId, anchor);
        List<ChapterEntity> ordered = getOrderedSeriesChapters(anchor.getSeriesId());
        int anchorIndex = -1;
        for (int i = 0; i < ordered.size(); i++) {
            if (Objects.equals(ordered.get(i).getId(), anchor.getId())) {
                anchorIndex = i;
                break;
            }
        }
        List<ChapterEntity> targetChapters = (anchorIndex >= 0)
                ? ordered.subList(0, anchorIndex + 1)
                : List.of(anchor);
        return markChaptersReadInternal(userId, anchor.getSeriesId(), targetChapters);
    }

    @Transactional
    public BatchReadResponse markVolumeRead(long userId, long volumeId) {
        VolumeEntity volume = findVolumeOrThrow(volumeId);
        assertCanAccessSeries(userId, findSeriesOrThrow(volume.getSeriesId()));
        List<ChapterEntity> volChapters = getOrderedVolumeChapters(volumeId);
        return markChaptersReadInternal(userId, volume.getSeriesId(), volChapters);
    }

    @Transactional
    public BatchReadResponse markVolumeUnread(long userId, long volumeId) {
        VolumeEntity volume = findVolumeOrThrow(volumeId);
        assertCanAccessSeries(userId, findSeriesOrThrow(volume.getSeriesId()));
        List<ChapterEntity> volChapters = getOrderedVolumeChapters(volumeId);
        return markChaptersUnreadInternal(userId, volume.getSeriesId(), volChapters);
    }

    @Transactional
    public BatchReadResponse markSeriesRead(long userId, long seriesId) {
        SeriesEntity series = findSeriesOrThrow(seriesId);
        assertCanAccessSeries(userId, series);
        List<ChapterEntity> ordered = getOrderedSeriesChapters(series.getId());
        return markChaptersReadInternal(userId, series.getId(), ordered);
    }

    @Transactional
    public BatchReadResponse markSeriesUnread(long userId, long seriesId) {
        SeriesEntity series = findSeriesOrThrow(seriesId);
        assertCanAccessSeries(userId, series);
        List<ChapterEntity> ordered = getOrderedSeriesChapters(series.getId());
        return markChaptersUnreadInternal(userId, series.getId(), ordered);
    }

    @Transactional(readOnly = true)
    public Optional<OnDeckCandidate> resolveOnDeckChapter(
            long userId,
            ChapterEntity latestTouchedChapter,
            ReadingProgressEntity latestProgress
    ) {
        if (latestTouchedChapter == null || latestProgress == null) {
            return Optional.empty();
        }
        if (!latestProgress.isCompleted()) {
            return Optional.of(new OnDeckCandidate(latestTouchedChapter, latestProgress));
        }

        List<ChapterEntity> orderedChapters = getOrderedSeriesChapters(latestTouchedChapter.getSeriesId());
        if (orderedChapters.isEmpty()) {
            return Optional.empty();
        }

        List<Long> chapterIds = orderedChapters.stream().map(ChapterEntity::getId).toList();
        Map<Long, ReadingProgressEntity> progressMap = new HashMap<>();
        for (ReadingProgressEntity rp : progressRepository.findByIdUserIdAndIdChapterIdIn(userId, chapterIds)) {
            progressMap.put(rp.getId().getChapterId(), rp);
        }

        int anchorIndex = -1;
        for (int i = 0; i < orderedChapters.size(); i++) {
            if (Objects.equals(orderedChapters.get(i).getId(), latestTouchedChapter.getId())) {
                anchorIndex = i;
                break;
            }
        }

        for (int i = anchorIndex + 1; i < orderedChapters.size(); i++) {
            ChapterEntity candidate = orderedChapters.get(i);
            ReadingProgressEntity progress = progressMap.get(candidate.getId());
            if (progress == null || !progress.isCompleted()) {
                return Optional.of(new OnDeckCandidate(candidate, progress));
            }
        }

        int limit = Math.min(Math.max(anchorIndex, 0), orderedChapters.size());
        for (int i = 0; i < limit; i++) {
            ChapterEntity candidate = orderedChapters.get(i);
            ReadingProgressEntity progress = progressMap.get(candidate.getId());
            if (progress == null || !progress.isCompleted()) {
                return Optional.of(new OnDeckCandidate(candidate, progress));
            }
        }

        return Optional.empty();
    }

    private BatchReadResponse markChaptersReadInternal(
            long userId,
            long seriesId,
            List<ChapterEntity> targetChapters
    ) {
        if (targetChapters.isEmpty()) {
            return new BatchReadResponse(0, seriesId);
        }

        List<Long> chapterIds = targetChapters.stream().map(ChapterEntity::getId).toList();
        Map<Long, ReadingProgressEntity> existingByChapterId = new HashMap<>();
        for (ReadingProgressEntity rp : progressRepository.findByIdUserIdAndIdChapterIdIn(userId, chapterIds)) {
            existingByChapterId.put(rp.getId().getChapterId(), rp);
        }

        Instant base = Instant.now();
        int updatedCount = 0;
        List<ReadingProgressEntity> toSave = new ArrayList<>();

        for (int i = 0; i < targetChapters.size(); i++) {
            ChapterEntity ch = targetChapters.get(i);
            boolean isAnchor = (i == targetChapters.size() - 1);
            String ts = monotonicIsoString(base, i);
            int targetTotalPages = ch.getTotalPages();
            int targetCurrentPage = Math.max(1, targetTotalPages);

            ReadingProgressEntity entity = existingByChapterId.get(ch.getId());
            if (entity == null || !entity.isCompleted()) {
                if (entity == null) {
                    entity = new ReadingProgressEntity();
                    entity.setId(new ReadingProgressId(userId, ch.getId()));
                }
                entity.setCurrentPage(targetCurrentPage);
                entity.setTotalPages(targetTotalPages);
                entity.setCompleted(true);
                entity.setCompletedAt(ts);
                entity.setLastReadAt(ts);
                toSave.add(entity);
                updatedCount++;
            } else if (isAnchor) {
                entity.setCurrentPage(targetCurrentPage);
                entity.setTotalPages(targetTotalPages);
                entity.setLastReadAt(ts);
                toSave.add(entity);
            }
        }

        if (!toSave.isEmpty()) {
            progressRepository.saveAll(toSave);
        }
        return new BatchReadResponse(updatedCount, seriesId);
    }

    private BatchReadResponse markChaptersUnreadInternal(
            long userId,
            long seriesId,
            List<ChapterEntity> targetChapters
    ) {
        if (targetChapters.isEmpty()) {
            return new BatchReadResponse(0, seriesId);
        }
        List<Long> chapterIds = targetChapters.stream().map(ChapterEntity::getId).toList();
        List<ReadingProgressEntity> existing = progressRepository.findByIdUserIdAndIdChapterIdIn(userId, chapterIds);
        if (existing.isEmpty()) {
            return new BatchReadResponse(0, seriesId);
        }
        progressRepository.deleteByUserIdAndChapterIds(userId, chapterIds);
        return new BatchReadResponse(existing.size(), seriesId);
    }

    private List<ChapterEntity> getOrderedVolumeChapters(long volumeId) {
        return chapterRepository.findByVolumeIdOrderByChapterNumberAsc(volumeId).stream()
                .sorted(Comparator
                        .comparingDouble((ChapterEntity ch) -> ch.getChapterNumber() != null ? ch.getChapterNumber() : 0.0)
                        .thenComparingLong(ch -> ch.getId() != null ? ch.getId() : 0L))
                .toList();
    }

    private void assertCanAccessChapter(long userId, ChapterEntity chapter) {
        ContentAccessService.AccessContext context = contentAccessService.resolveContextByUserId(userId);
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

    private void assertCanAccessSeries(long userId, SeriesEntity series) {
        ContentAccessService.AccessContext context = contentAccessService.resolveContextByUserId(userId);
        if (!context.canAccessSeries(series)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Access denied to this series");
        }
    }

    private ChapterEntity findChapterOrThrow(long chapterId) {
        return chapterRepository.findById(chapterId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Chapter not found: " + chapterId));
    }

    private VolumeEntity findVolumeOrThrow(long volumeId) {
        return volumeRepository.findById(volumeId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Volume not found: " + volumeId));
    }

    private SeriesEntity findSeriesOrThrow(long seriesId) {
        return seriesRepository.findById(seriesId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Series not found: " + seriesId));
    }

    static String monotonicIsoString(Instant base, int offsetIndex) {
        Instant step = base.truncatedTo(ChronoUnit.MICROS).plus(offsetIndex, ChronoUnit.MICROS);
        return FIXED_MICROS_INSTANT.format(step);
    }
}
