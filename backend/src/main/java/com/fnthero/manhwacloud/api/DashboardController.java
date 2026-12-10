package com.fnthero.manhwacloud.api;

import com.fnthero.manhwacloud.domain.ChapterEntity;
import com.fnthero.manhwacloud.domain.ChapterRepository;
import com.fnthero.manhwacloud.domain.ReadingProgressEntity;
import com.fnthero.manhwacloud.domain.ReadingProgressRepository;
import com.fnthero.manhwacloud.domain.SeriesEntity;
import com.fnthero.manhwacloud.domain.SeriesRepository;
import com.fnthero.manhwacloud.metadata.SeriesTagService;
import com.fnthero.manhwacloud.reader.ReaderSettingsResolver;
import com.fnthero.manhwacloud.security.AuthenticatedUser;
import com.fnthero.manhwacloud.security.ContentAccessService;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/dashboard")
public class DashboardController {

    private final ReadingProgressRepository progressRepository;
    private final ChapterRepository chapterRepository;
    private final SeriesRepository seriesRepository;
    private final ReaderSettingsResolver readerSettingsResolver;
    private final ReadingProgressBatchService batchService;
    private final SeriesTagService seriesTagService;
    private final SmartFilterService smartFilterService;
    private final ContentAccessService contentAccessService;

    public DashboardController(
            ReadingProgressRepository progressRepository,
            ChapterRepository chapterRepository,
            SeriesRepository seriesRepository,
            ReaderSettingsResolver readerSettingsResolver,
            ReadingProgressBatchService batchService,
            SeriesTagService seriesTagService,
            SmartFilterService smartFilterService,
            ContentAccessService contentAccessService
    ) {
        this.progressRepository = progressRepository;
        this.chapterRepository = chapterRepository;
        this.seriesRepository = seriesRepository;
        this.readerSettingsResolver = readerSettingsResolver;
        this.batchService = batchService;
        this.seriesTagService = seriesTagService;
        this.smartFilterService = smartFilterService;
        this.contentAccessService = contentAccessService;
    }

    @GetMapping
    public ApiDtos.DashboardResponseDto getDashboard(Authentication authentication) {
        long userId = (authentication != null && authentication.getPrincipal() instanceof AuthenticatedUser u)
                ? u.userId()
                : 0L;

        Set<Long> seenSeriesIds = new LinkedHashSet<>();
        Set<Long> neededSeriesIds = new LinkedHashSet<>();
        List<RawOnDeckEntry> rawOnDeck = new ArrayList<>();

        List<ChapterEntity> allChapters = chapterRepository.findAll();
        Map<Long, ChapterEntity> chaptersById = new HashMap<>();
        Map<Long, int[]> chapterCountsBySeries = new HashMap<>();
        for (ChapterEntity ch : allChapters) {
            chaptersById.put(ch.getId(), ch);
            int[] counts = chapterCountsBySeries.computeIfAbsent(ch.getSeriesId(), k -> new int[]{0, 0});
            counts[0]++;
            if ("GDRIVE_ENC".equalsIgnoreCase(ch.getStorageType())) {
                counts[1]++;
            }
        }

        ContentAccessService.AccessContext access = contentAccessService.resolveContext(authentication);
        List<SeriesEntity> allSeries = seriesRepository.findAll().stream()
                .filter(access::canAccessSeries)
                .toList();
        Map<Long, SeriesEntity> seriesById = new HashMap<>();
        for (SeriesEntity s : allSeries) {
            seriesById.put(s.getId(), s);
        }

        List<ReadingProgressEntity> recentProgress = (userId > 0)
                ? progressRepository.findByIdUserIdOrderByLastReadAtDesc(userId)
                : List.of();
        for (ReadingProgressEntity progress : recentProgress) {
            if (rawOnDeck.size() >= 12) {
                break;
            }
            ChapterEntity chapter = chaptersById.get(progress.getId().getChapterId());
            if (chapter == null || !seenSeriesIds.add(chapter.getSeriesId())) {
                continue;
            }
            SeriesEntity series = seriesById.get(chapter.getSeriesId());
            if (series == null) {
                continue;
            }

            Optional<ReadingProgressBatchService.OnDeckCandidate> candidateOpt =
                    batchService.resolveOnDeckChapter(userId, chapter, progress);
            if (candidateOpt.isEmpty()) {
                continue;
            }

            ReadingProgressBatchService.OnDeckCandidate candidate = candidateOpt.get();
            ChapterEntity onDeckChapter = candidate.chapter();
            ApiDtos.ReadingProgressDto progressDto = candidate.progress() != null
                    ? ApiDtos.ReadingProgressDto.from(candidate.progress())
                    : null;
            ReaderSettingsResolver.ResolvedSettings resolved =
                    readerSettingsResolver.resolveForChapter(onDeckChapter.getId(), userId).settings();
            String summary = resolved.readDirection() + " · " + resolved.pageSize() + "P";

            rawOnDeck.add(new RawOnDeckEntry(series, onDeckChapter, progressDto, summary));
            neededSeriesIds.add(series.getId());
        }

        List<SeriesEntity> recentlyAddedEntities = allSeries.stream()
                .sorted(Comparator.comparing(
                        (SeriesEntity s) -> SmartFilterService.parseInstantOrMin(s.getCreatedAt()),
                        Comparator.reverseOrder()))
                .limit(12)
                .toList();
        List<SeriesEntity> recentlyUpdatedEntities = allSeries.stream()
                .sorted(Comparator.comparing(
                        (SeriesEntity s) -> SmartFilterService.parseInstantOrMin(s.getUpdatedAt()),
                        Comparator.reverseOrder()))
                .limit(12)
                .toList();

        for (SeriesEntity s : recentlyAddedEntities) {
            neededSeriesIds.add(s.getId());
        }
        for (SeriesEntity s : recentlyUpdatedEntities) {
            neededSeriesIds.add(s.getId());
        }

        Map<Long, List<String>> tagsBySeries = seriesTagService.getTagsBySeriesIds(neededSeriesIds);

        List<ApiDtos.DashboardItemDto> onDeck = rawOnDeck.stream()
                .map(entry -> {
                    SeriesEntity s = entry.series();
                    int[] counts = chapterCountsBySeries.getOrDefault(s.getId(), new int[]{0, 0});
                    List<String> tags = tagsBySeries.getOrDefault(s.getId(), List.of());
                    return new ApiDtos.DashboardItemDto(
                            ApiDtos.SeriesDto.from(s, counts[0], counts[1], tags),
                            ApiDtos.ChapterDto.from(entry.chapter(), entry.progressDto()),
                            entry.progressDto(),
                            entry.summary()
                    );
                })
                .toList();

        List<ApiDtos.SeriesDto> recentlyAdded = recentlyAddedEntities.stream()
                .map(s -> {
                    int[] counts = chapterCountsBySeries.getOrDefault(s.getId(), new int[]{0, 0});
                    List<String> tags = tagsBySeries.getOrDefault(s.getId(), List.of());
                    return ApiDtos.SeriesDto.from(s, counts[0], counts[1], tags);
                })
                .toList();

        List<ApiDtos.SeriesDto> recentlyUpdated = recentlyUpdatedEntities.stream()
                .map(s -> {
                    int[] counts = chapterCountsBySeries.getOrDefault(s.getId(), new int[]{0, 0});
                    List<String> tags = tagsBySeries.getOrDefault(s.getId(), List.of());
                    return ApiDtos.SeriesDto.from(s, counts[0], counts[1], tags);
                })
                .toList();

        List<ApiDtos.CustomShelfDto> customShelves = smartFilterService.buildPinnedCustomShelves(
                userId, 12, allSeries, allChapters, recentProgress);
        return new ApiDtos.DashboardResponseDto(onDeck, recentlyAdded, recentlyUpdated, customShelves);
    }

    private record RawOnDeckEntry(
            SeriesEntity series,
            ChapterEntity chapter,
            ApiDtos.ReadingProgressDto progressDto,
            String summary
    ) {
    }
}
