package com.fnthero.manhwacloud.metadata;

import com.fnthero.manhwacloud.domain.SeriesTagEntity;
import com.fnthero.manhwacloud.domain.SeriesTagId;
import com.fnthero.manhwacloud.domain.SeriesTagRepository;
import com.fnthero.manhwacloud.domain.TagEntity;
import com.fnthero.manhwacloud.domain.TagRepository;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class SeriesTagService {

    private static final Comparator<String> TAG_COMPARATOR =
            String.CASE_INSENSITIVE_ORDER.thenComparing(Comparator.naturalOrder());

    private final TagRepository tagRepository;
    private final SeriesTagRepository seriesTagRepository;

    public SeriesTagService(TagRepository tagRepository, SeriesTagRepository seriesTagRepository) {
        this.tagRepository = tagRepository;
        this.seriesTagRepository = seriesTagRepository;
    }

    @Transactional
    public void syncSeriesTags(long seriesId, Collection<String> rawTags) {
        Map<String, String> deduplicated = new LinkedHashMap<>();
        if (rawTags != null) {
            for (String raw : rawTags) {
                if (raw == null) {
                    continue;
                }
                String trimmed = raw.trim();
                if (trimmed.isEmpty()) {
                    continue;
                }
                deduplicated.putIfAbsent(trimmed.toLowerCase(Locale.ROOT), trimmed);
            }
        }

        seriesTagRepository.deleteByIdSeriesId(seriesId);
        seriesTagRepository.flush();

        if (deduplicated.isEmpty()) {
            return;
        }

        Set<Long> resolvedTagIds = new LinkedHashSet<>();
        for (String tagName : deduplicated.values()) {
            TagEntity tag = tagRepository.findByNameIgnoreCase(tagName)
                    .orElseGet(() -> {
                        TagEntity created = new TagEntity();
                        created.setName(tagName);
                        return tagRepository.save(created);
                    });
            resolvedTagIds.add(tag.getId());
        }

        List<SeriesTagEntity> mappings = resolvedTagIds.stream()
                .map(tagId -> new SeriesTagEntity(new SeriesTagId(seriesId, tagId)))
                .toList();
        seriesTagRepository.saveAll(mappings);
        seriesTagRepository.flush();
    }

    @Transactional(readOnly = true)
    public List<String> getTagsBySeriesId(long seriesId) {
        List<SeriesTagEntity> mappings = seriesTagRepository.findByIdSeriesId(seriesId);
        if (mappings.isEmpty()) {
            return List.of();
        }
        List<Long> tagIds = mappings.stream()
                .map(m -> m.getId().getTagId())
                .toList();
        return tagRepository.findAllById(tagIds).stream()
                .map(TagEntity::getName)
                .sorted(TAG_COMPARATOR)
                .toList();
    }

    @Transactional(readOnly = true)
    public Map<Long, List<String>> getTagsBySeriesIds(Collection<Long> seriesIds) {
        if (seriesIds == null || seriesIds.isEmpty()) {
            return Map.of();
        }
        Map<Long, List<String>> result = new LinkedHashMap<>();
        for (Long id : seriesIds) {
            if (id != null) {
                result.put(id, List.of());
            }
        }
        if (result.isEmpty()) {
            return Map.of();
        }

        List<SeriesTagEntity> mappings = seriesTagRepository.findByIdSeriesIdIn(result.keySet());
        if (mappings.isEmpty()) {
            return result;
        }

        Set<Long> tagIds = new LinkedHashSet<>();
        for (SeriesTagEntity mapping : mappings) {
            tagIds.add(mapping.getId().getTagId());
        }

        Map<Long, String> tagNamesById = new HashMap<>();
        for (TagEntity tag : tagRepository.findAllById(tagIds)) {
            tagNamesById.put(tag.getId(), tag.getName());
        }

        Map<Long, List<String>> grouped = new HashMap<>();
        for (SeriesTagEntity mapping : mappings) {
            String name = tagNamesById.get(mapping.getId().getTagId());
            if (name != null) {
                grouped.computeIfAbsent(mapping.getId().getSeriesId(), k -> new ArrayList<>()).add(name);
            }
        }

        for (Map.Entry<Long, List<String>> entry : grouped.entrySet()) {
            result.put(entry.getKey(), entry.getValue().stream().sorted(TAG_COMPARATOR).toList());
        }
        return result;
    }
}
