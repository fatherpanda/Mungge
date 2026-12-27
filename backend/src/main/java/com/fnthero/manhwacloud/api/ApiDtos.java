package com.fnthero.manhwacloud.api;

import com.fnthero.manhwacloud.domain.BackupHistoryEntity;
import com.fnthero.manhwacloud.domain.ChapterEntity;
import com.fnthero.manhwacloud.domain.ChapterPageEntity;
import com.fnthero.manhwacloud.domain.IngestJobEntity;
import com.fnthero.manhwacloud.domain.LibraryEntity;
import com.fnthero.manhwacloud.domain.ReadingProgressEntity;
import com.fnthero.manhwacloud.domain.SeriesEntity;
import com.fnthero.manhwacloud.domain.VolumeEntity;
import com.fnthero.manhwacloud.reader.ReaderSettingsResolver;
import java.util.List;

/**
 * REST API response DTOs aligned with frontend TypeScript models.
 */
public final class ApiDtos {

    private ApiDtos() {
    }

    public record LibraryDto(
            long id,
            String name,
            String type,
            String groupingMode,
            String defaultStorageType,
            String watchPath,
            List<String> watchPaths,
            boolean deleteSourceAfterIngest,
            long seriesCount,
            String lastScannedAt,
            String createdAt
    ) {
        public static LibraryDto from(LibraryEntity e, long seriesCount) {
            List<String> fallbackPaths = (e.getWatchPath() != null && !e.getWatchPath().isBlank())
                    ? List.of(e.getWatchPath())
                    : List.of();
            return from(e, seriesCount, fallbackPaths);
        }

        public static LibraryDto from(LibraryEntity e, long seriesCount, List<String> watchPaths) {
            return from(e, seriesCount, watchPaths, true);
        }

        public static LibraryDto from(LibraryEntity e, long seriesCount, List<String> watchPaths, boolean admin) {
            List<String> resolvedPaths = admin && watchPaths != null ? watchPaths : List.of();
            String primaryPath = !resolvedPaths.isEmpty() ? resolvedPaths.get(0) : (admin ? e.getWatchPath() : null);
            return new LibraryDto(
                    e.getId(),
                    e.getName(),
                    e.getType(),
                    e.getGroupingMode(),
                    e.getDefaultStorageType(),
                    primaryPath,
                    resolvedPaths,
                    e.isDeleteSourceAfterIngest(),
                    seriesCount,
                    e.getLastScannedAt(),
                    e.getCreatedAt()
            );
        }
    }

    public record SeriesDto(
            long id,
            long libraryId,
            String title,
            String sortTitle,
            boolean titleLocked,
            boolean coverLocked,
            String localizedTitle,
            String summary,
            String author,
            String artist,
            String publisher,
            String publicationStatus,
            String ageRating,
            String coverPath,
            int totalPages,
            int totalChapters,
            int cloudSyncedChapters,
            List<String> tags,
            String createdAt,
            String updatedAt
    ) {
        public static SeriesDto from(SeriesEntity e) {
            return from(e, 0, 0, List.of());
        }

        public static SeriesDto from(SeriesEntity e, int totalChapters, int cloudSyncedChapters) {
            return from(e, totalChapters, cloudSyncedChapters, List.of());
        }

        public static SeriesDto from(SeriesEntity e, int totalChapters, int cloudSyncedChapters, List<String> tags) {
            return new SeriesDto(
                    e.getId(),
                    e.getLibraryId(),
                    e.getTitle(),
                    e.getSortTitle(),
                    e.isTitleLocked(),
                    e.isCoverLocked(),
                    e.getLocalizedTitle(),
                    e.getSummary(),
                    e.getAuthor(),
                    e.getArtist(),
                    e.getPublisher(),
                    e.getPublicationStatus(),
                    e.getAgeRating(),
                    e.getCoverPath(),
                    e.getTotalPages(),
                    totalChapters,
                    cloudSyncedChapters,
                    tags != null ? List.copyOf(tags) : List.of(),
                    e.getCreatedAt(),
                    e.getUpdatedAt()
            );
        }
    }

    public record ReadingProgressDto(
            long userId,
            long chapterId,
            int currentPage,
            int totalPages,
            boolean isCompleted,
            String completedAt,
            String lastReadAt,
            Long revision
    ) {
        public static ReadingProgressDto from(ReadingProgressEntity e) {
            return from(e, null);
        }

        public static ReadingProgressDto from(ReadingProgressEntity e, Long revision) {
            return new ReadingProgressDto(
                    e.getId().getUserId(),
                    e.getId().getChapterId(),
                    e.getCurrentPage(),
                    e.getTotalPages(),
                    e.isCompleted(),
                    e.getCompletedAt(),
                    e.getLastReadAt(),
                    revision
            );
        }
    }

    public record ChapterDto(
            long id,
            long libraryId,
            long volumeId,
            long seriesId,
            double chapterNumber,
            String title,
            int totalPages,
            long fileSize,
            String fileFormat,
            String storageType,
            String localPath,
            String gdriveFileId,
            String encryptedName,
            String originalFilename,
            boolean isCached,
            boolean isPinned,
            String cachedAt,
            String lastAccessedAt,
            String coverPath,
            String updatedAt,
            Long progressRevision,
            long contentVersion,
            int archivedRecordCount,
            Boolean firstPageSingle,
            ReadingProgressDto progress
    ) {
        public static ChapterDto from(ChapterEntity e, ReadingProgressDto progress) {
            return from(e, progress, null);
        }

        public static ChapterDto from(ChapterEntity e, ReadingProgressDto progress, Long progressRevision) {
            return from(e, progress, progressRevision, 0, null);
        }

        public static ChapterDto from(ChapterEntity e, ReadingProgressDto progress, Long progressRevision,
                int archived, Boolean firstPageSingle) {
            return new ChapterDto(
                    e.getId(),
                    e.getLibraryId(),
                    e.getVolumeId(),
                    e.getSeriesId(),
                    e.getChapterNumber() != null ? e.getChapterNumber() : 0.0,
                    e.getTitle(),
                    e.getTotalPages(),
                    e.getFileSize(),
                    e.getFileFormat(),
                    e.getStorageType(),
                    e.getLocalPath(),
                    e.getGdriveFileId(),
                    e.getEncryptedName(),
                    e.getOriginalFilename(),
                    e.isCached(),
                    e.isPinned(),
                    e.getCachedAt(),
                    e.getLastAccessedAt(),
                    e.getCoverPath(),
                    e.getUpdatedAt(),
                    progressRevision,
                    e.getContentVersion(),
                    archived,
                    firstPageSingle,
                    progress
            );
        }
    }

    public record VolumeDto(
            long id,
            long seriesId,
            double volumeNumber,
            String name,
            String coverPath,
            List<ChapterDto> chapters
    ) {
        public static VolumeDto from(VolumeEntity e, List<ChapterDto> chapters) {
            return new VolumeDto(
                    e.getId(),
                    e.getSeriesId(),
                    e.getVolumeNumber() != null ? e.getVolumeNumber() : 0.0,
                    e.getName(),
                    e.getCoverPath(),
                    chapters
            );
        }
    }

    public record ChapterPageDto(
            long id,
            long chapterId,
            int pageNumber,
            String entryName,
            int width,
            int height,
            boolean isDoubleSpread,
            boolean thumbnailGenerated
    ) {
        public static ChapterPageDto from(ChapterPageEntity e) {
            return new ChapterPageDto(
                    e.getId(),
                    e.getChapterId(),
                    e.getPageNumber(),
                    e.getEntryName(),
                    e.getWidth(),
                    e.getHeight(),
                    e.isDoubleSpread(),
                    e.isThumbnailGenerated()
            );
        }
    }

    public record DashboardItemDto(
            SeriesDto series,
            ChapterDto chapter,
            ReadingProgressDto progress,
            String settingSummary
    ) {
    }

    public record CustomShelfDto(
            long smartFilterId,
            String name,
            int totalCount,
            List<SeriesDto> items
    ) {
    }

    public record DashboardResponseDto(
            List<DashboardItemDto> onDeck,
            List<SeriesDto> recentlyAdded,
            List<SeriesDto> recentlyUpdated,
            List<CustomShelfDto> customShelves
    ) {
        public DashboardResponseDto(
                List<DashboardItemDto> onDeck,
                List<SeriesDto> recentlyAdded,
                List<SeriesDto> recentlyUpdated
        ) {
            this(onDeck, recentlyAdded, recentlyUpdated, List.of());
        }
    }

    public record SeriesDetailResponseDto(
            SeriesDto series,
            List<VolumeDto> volumes,
            List<ChapterDto> chapters,
            ReaderSettingsResolver.ResolvedSettings settings
    ) {
    }

    public record IngestJobDto(
            long id,
            long libraryId,
            String sourceFilename,
            String encryptedName,
            int progressPercent,
            String status,
            int retryCount,
            String errorMessage,
            String createdAt,
            String updatedAt
    ) {
        public static IngestJobDto from(IngestJobEntity e) {
            int pct = switch (e.getStatus()) {
                case "DONE", "SKIPPED_DUPLICATE" -> 100;
                case "UPLOADED" -> 85;
                case "UPLOADING" -> 50;
                case "EXTRACTING" -> 25;
                default -> 0;
            };
            return new IngestJobDto(
                    e.getId(),
                    e.getLibraryId(),
                    e.getOriginalFilename(),
                    e.getEncryptedName(),
                    pct,
                    e.getStatus(),
                    e.getRetryCount(),
                    e.getErrorMessage(),
                    e.getCreatedAt(),
                    e.getUpdatedAt()
            );
        }
    }

    public record BackupItemDto(
            String id,
            String filename,
            long sizeBytes,
            String createdAt,
            String storageType,
            String status
    ) {
        public static BackupItemDto from(BackupHistoryEntity e) {
            String mappedStatus = "SUCCESS".equalsIgnoreCase(e.getStatus()) ? "COMPLETED" : e.getStatus();
            String storage = (e.getGdriveFileId() != null && !e.getGdriveFileId().isBlank())
                    ? "GDRIVE_ENC"
                    : "LOCAL";
            return new BackupItemDto(
                    String.valueOf(e.getId()),
                    e.getFilename(),
                    e.getFileSize(),
                    e.getCreatedAt(),
                    storage,
                    mappedStatus
            );
        }
    }
}
