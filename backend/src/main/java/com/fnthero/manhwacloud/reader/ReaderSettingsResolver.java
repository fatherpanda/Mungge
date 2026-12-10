package com.fnthero.manhwacloud.reader;

import com.fnthero.manhwacloud.domain.ChapterEntity;
import com.fnthero.manhwacloud.domain.ChapterRepository;
import com.fnthero.manhwacloud.domain.LibraryEntity;
import com.fnthero.manhwacloud.domain.LibraryRepository;
import com.fnthero.manhwacloud.domain.ReaderSettingEntity;
import com.fnthero.manhwacloud.domain.ReaderSettingRepository;
import java.util.Optional;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Resolves hierarchical reader settings in exact 5-level inheritance order:
 * 1) LIBRARY (userId=0)
 * 2) SERIES  (userId=0)
 * 3) SERIES  (userId=me)
 * 4) CHAPTER (userId=0)
 * 5) CHAPTER (userId=me)
 */
@Service
public class ReaderSettingsResolver {

    public static final long SHARED_USER_ID = 0L;
    public static final String DEFAULT_DEVICE_KEY = "DEFAULT";

    private final ReaderSettingRepository settingRepository;
    private final ChapterRepository chapterRepository;
    private final LibraryRepository libraryRepository;

    public ReaderSettingsResolver(
            ReaderSettingRepository settingRepository,
            ChapterRepository chapterRepository,
            LibraryRepository libraryRepository
    ) {
        this.settingRepository = settingRepository;
        this.chapterRepository = chapterRepository;
        this.libraryRepository = libraryRepository;
    }

    @Transactional(readOnly = true)
    public ResolvedResponse resolveForChapter(long chapterId, long userId) {
        ChapterEntity chapter = chapterRepository.findById(chapterId)
                .orElseThrow(() -> new IllegalArgumentException("Chapter not found: " + chapterId));
        LibraryEntity library = libraryRepository.findById(chapter.getLibraryId()).orElse(null);

        MutableState state = MutableState.defaultsForLibrary(library);

        // 1. LIBRARY (shared userId=0)
        findSetting("LIBRARY", chapter.getLibraryId(), SHARED_USER_ID)
                .ifPresent(s -> state.apply(s, "LIBRARY"));
        // 2. SERIES (shared userId=0)
        findSetting("SERIES", chapter.getSeriesId(), SHARED_USER_ID)
                .ifPresent(s -> state.apply(s, "SERIES"));
        // 3. SERIES (personal userId=me)
        if (userId > 0) {
            findSetting("SERIES", chapter.getSeriesId(), userId)
                    .ifPresent(s -> state.apply(s, "SERIES"));
        }
        // 4. CHAPTER (shared userId=0)
        findSetting("CHAPTER", chapter.getId(), SHARED_USER_ID)
                .ifPresent(s -> state.apply(s, "CHAPTER"));
        // 5. CHAPTER (personal userId=me)
        if (userId > 0) {
            findSetting("CHAPTER", chapter.getId(), userId)
                    .ifPresent(s -> state.apply(s, "CHAPTER"));
        }

        return state.toResponse();
    }

    @Transactional(readOnly = true)
    public ResolvedResponse resolveForSeries(long libraryId, long seriesId, long userId) {
        LibraryEntity library = libraryRepository.findById(libraryId).orElse(null);
        MutableState state = MutableState.defaultsForLibrary(library);

        findSetting("LIBRARY", libraryId, SHARED_USER_ID)
                .ifPresent(s -> state.apply(s, "LIBRARY"));
        findSetting("SERIES", seriesId, SHARED_USER_ID)
                .ifPresent(s -> state.apply(s, "SERIES"));
        if (userId > 0) {
            findSetting("SERIES", seriesId, userId)
                    .ifPresent(s -> state.apply(s, "SERIES"));
        }
        return state.toResponse();
    }

    @Transactional
    public ReaderSettingEntity upsert(
            String scopeType,
            long scopeId,
            long userId,
            String readDirection,
            Integer pageSize,
            Boolean firstPageSingle,
            String pageEffect,
            Integer webtoonSideMargin,
            boolean clearWebtoonSideMargin,
            String backgroundTheme
    ) {
        ReaderSettingEntity entity = findSetting(scopeType, scopeId, userId)
                .orElseGet(() -> {
                    ReaderSettingEntity e = new ReaderSettingEntity();
                    e.setScopeType(scopeType);
                    e.setScopeId(scopeId);
                    e.setUserId(userId);
                    e.setDeviceKey(DEFAULT_DEVICE_KEY);
                    return e;
                });

        if (readDirection != null) {
            entity.setReadDirection(readDirection);
        }
        if (pageSize != null) {
            entity.setPageSize(pageSize);
        }
        if (firstPageSingle != null) {
            entity.setFirstPageSingle(firstPageSingle);
        }
        if (pageEffect != null) {
            entity.setPageEffect(pageEffect);
        }
        if (webtoonSideMargin != null || clearWebtoonSideMargin) {
            entity.setWebtoonSideMargin(webtoonSideMargin);
        }
        if (backgroundTheme != null) {
            entity.setBackgroundTheme(backgroundTheme);
        }
        return settingRepository.save(entity);
    }

    @Transactional
    public void delete(String scopeType, long scopeId, long userId) {
        findSetting(scopeType, scopeId, userId).ifPresent(settingRepository::delete);
    }

    private Optional<ReaderSettingEntity> findSetting(String scopeType, long scopeId, long userId) {
        return settingRepository.findByScopeTypeAndScopeIdAndUserIdAndDeviceKey(
                scopeType, scopeId, userId, DEFAULT_DEVICE_KEY
        );
    }

    private static final class MutableState {
        String readDirection;
        int pageSize;
        boolean firstPageSingle;
        String pageEffect;
        int webtoonSideMargin;
        String backgroundTheme;

        String readDirectionSource = "LIBRARY";
        String pageSizeSource = "LIBRARY";
        String firstPageSingleSource = "LIBRARY";
        String pageEffectSource = "LIBRARY";
        String webtoonSideMarginSource = "LIBRARY";
        String backgroundThemeSource = "LIBRARY";

        static MutableState defaultsForLibrary(LibraryEntity library) {
            MutableState s = new MutableState();
            boolean isWebtoon = library != null && "WEBTOON".equalsIgnoreCase(library.getType());
            boolean isComic = library != null && "COMIC".equalsIgnoreCase(library.getType());
            s.readDirection = isWebtoon ? "TB" : (isComic ? "LTR" : "RTL");
            s.pageSize = 1;
            s.firstPageSingle = true;
            s.pageEffect = "slide";
            s.backgroundTheme = "dark";
            return s;
        }

        void apply(ReaderSettingEntity entity, String scopeSource) {
            if (entity.getReadDirection() != null) {
                this.readDirection = entity.getReadDirection();
                this.readDirectionSource = scopeSource;
            }
            if (entity.getPageSize() != null) {
                this.pageSize = entity.getPageSize();
                this.pageSizeSource = scopeSource;
            }
            if (entity.getFirstPageSingle() != null) {
                this.firstPageSingle = entity.getFirstPageSingle();
                this.firstPageSingleSource = scopeSource;
            }
            if (entity.getPageEffect() != null) {
                this.pageEffect = entity.getPageEffect();
                this.pageEffectSource = scopeSource;
            }
            if (entity.getWebtoonSideMargin() != null) {
                this.webtoonSideMargin = entity.getWebtoonSideMargin();
                this.webtoonSideMarginSource = scopeSource;
            }
            if (entity.getBackgroundTheme() != null) {
                this.backgroundTheme = entity.getBackgroundTheme();
                this.backgroundThemeSource = scopeSource;
            }
        }

        ResolvedResponse toResponse() {
            return new ResolvedResponse(
                    new ResolvedSettings(readDirection, pageSize, firstPageSingle, pageEffect, webtoonSideMargin, backgroundTheme),
                    new SettingSources(
                            readDirectionSource,
                            pageSizeSource,
                            firstPageSingleSource,
                            pageEffectSource,
                            webtoonSideMarginSource,
                            backgroundThemeSource
                    )
            );
        }
    }

    public record ResolvedSettings(
            String readDirection,
            int pageSize,
            boolean firstPageSingle,
            String pageEffect,
            int webtoonSideMargin,
            String backgroundTheme
    ) {
    }

    public record SettingSources(
            String readDirection,
            String pageSize,
            String firstPageSingle,
            String pageEffect,
            String webtoonSideMargin,
            String backgroundTheme
    ) {
    }

    public record ResolvedResponse(
            ResolvedSettings settings,
            SettingSources sources
    ) {
    }
}
