export type LibraryType = 'MANGA' | 'COMIC' | 'WEBTOON'
export type GroupingMode = 'AUTO_SERIES' | 'MANUAL_FLAT'
export type StorageType = 'LOCAL' | 'GDRIVE_ENC'
export type PublicationStatus = 'ONGOING' | 'COMPLETED' | 'HIATUS'
export type AgeRating = 'EVERYONE' | 'TEEN' | 'MATURE' | 'ADULT'
export type FileFormat = 'CBZ' | 'CBR' | 'CB7'
export type UserRole = 'ADMIN' | 'USER'
export type UserPermission =
  | 'FILE_DOWNLOAD'
  | 'PAGE_STREAMING'
  | 'OPDS_ACCESS'
  | 'KOREADER_SYNC'
  | 'CHANGE_PASSWORD'
  | 'BOOKMARK_EDIT'
export type LibraryViewMode = 'grid' | 'list'

export type ReadDirection = 'RTL' | 'LTR' | 'TB'
export type PageSize = 1 | 2
export type PageEffect = 'slide' | 'fade' | 'none'
export type PageFitMode = 'screen' | 'height' | 'width'
export type ReaderDeviceKey = 'DEFAULT' | 'PHONE' | 'TABLET' | 'PC'
export type ReaderScopeType = 'LIBRARY' | 'SERIES' | 'CHAPTER'
export type IngestStatus = 'PENDING' | 'EXTRACTING' | 'UPLOADING' | 'UPLOADED' | 'DONE' | 'FAILED' | 'SKIPPED_DUPLICATE'

export interface Library {
  id: number
  name: string
  type: LibraryType
  groupingMode: GroupingMode
  defaultStorageType: StorageType
  watchPath: string | null
  watchPaths?: string[]
  deleteSourceAfterIngest: boolean
  seriesCount?: number
  lastScannedAt?: string | null
  createdAt: string
}

export interface Series {
  id: number
  libraryId: number
  title: string
  sortTitle: string
  titleLocked: boolean
  coverLocked: boolean
  localizedTitle: string | null
  summary: string | null
  author: string | null
  artist: string | null
  publisher: string | null
  publicationStatus: PublicationStatus
  ageRating: AgeRating
  coverPath: string | null
  totalPages: number
  totalChapters?: number
  cloudSyncedChapters?: number
  tags?: string[]
  createdAt: string
  updatedAt: string
}

export interface Volume {
  id: number
  seriesId: number
  volumeNumber: number
  name: string
  coverPath: string | null
  chapters?: Chapter[]
}

export interface Chapter {
  id: number
  libraryId: number
  volumeId: number
  seriesId: number
  chapterNumber: number
  title: string
  totalPages: number
  fileSize: number
  fileFormat: FileFormat
  storageType: StorageType
  localPath: string | null
  gdriveFileId: string | null
  encryptedName: string | null
  originalFilename: string
  isCached: boolean
  isPinned?: boolean
  cachedAt: string | null
  lastAccessedAt: string | null
  coverPath: string | null
  updatedAt: string
  firstPageSingle?: boolean | null
  contentVersion?: number
  archivedRecordCount?: number
  progressRevision?: number | null
  progress?: ReadingProgress | null
}

export interface ChapterPage {
  id: number
  chapterId: number
  pageNumber: number
  entryName: string
  width: number
  height: number
  isDoubleSpread: boolean
  thumbnailGenerated: boolean
}

export interface ReaderSettings {
  id?: number
  scopeType: ReaderScopeType
  scopeId: number
  userId: number
  deviceKey: string
  readDirection: ReadDirection | null
  pageSize: PageSize | null
  firstPageSingle: boolean | null
  pageEffect: PageEffect | null
  webtoonSideMargin: number | null
  fitMode: PageFitMode | null
  backgroundTheme: string | null
  brightness: number | null
  contrast: number | null
  gutter: number | null
  autoHideMs: number | null
}

export interface ResolvedReaderSettings {
  readDirection: ReadDirection
  pageSize: PageSize
  firstPageSingle: boolean
  pageEffect: PageEffect
  webtoonSideMargin: number
  fitMode: PageFitMode
  backgroundTheme: string
  brightness: number
  contrast: number
  gutter: number
  autoHideMs: number
}

export type ReaderSettingKey = keyof ResolvedReaderSettings

export type ReaderSettingSources = Record<ReaderSettingKey, ReaderScopeType>

export interface ResolvedReaderSettingsResponse {
  settings: ResolvedReaderSettings
  sources: ReaderSettingSources
}

export interface ReadingProgress {
  userId: number
  chapterId: number
  currentPage: number
  totalPages: number
  isCompleted: boolean
  completedAt: string | null
  lastReadAt: string
  revision?: number | null
}

export type LibraryAccessMode = 'ALL' | 'SELECTED' | 'PENDING'

export interface User {
  libraryAccessMode?: LibraryAccessMode
  id: number
  username: string
  role: UserRole
  maxAgeRating: AgeRating
  hasApiKey?: boolean
  hasMihonKey?: boolean
  hasKoreaderKey?: boolean
  sharedLegacyKey?: boolean
  opdsUrlLastUsed?: string | null
  defaultLibraryView: LibraryViewMode
}

export interface IngestJob {
  id: number
  libraryId: number
  sourceFilename: string
  encryptedName?: string | null
  progressPercent?: number
  status: IngestStatus
  retryCount: number
  errorMessage: string | null
  createdAt: string
  updatedAt: string
}

export interface DuplicateChapterEntry {
  id: number
  libraryId: number
  libraryName: string
  seriesId: number
  seriesTitle: string
  title: string
  filename: string
  storageType: StorageType
}

export interface DuplicateFileGroup {
  checksum: string
  count: number
  chapters: DuplicateChapterEntry[]
}

export interface DuplicatesResponse {
  groups: DuplicateFileGroup[]
}

export interface AuthStatusResponse {
  setupRequired: boolean
  authenticated: boolean
  user?: User | null
}

export interface DashboardItem {
  series: Series
  chapter: Chapter
  progress?: ReadingProgress | null
  settingSummary?: string
}

export interface DashboardResponse {
  onDeck: DashboardItem[]
  recentlyAdded: Series[]
  recentlyUpdated: Series[]
  customShelves?: CustomShelf[]
}

export interface SeriesDetailResponse {
  series: Series
  volumes: Volume[]
  chapters: Chapter[]
  settings?: Partial<ResolvedReaderSettings>
}

export interface LibraryUpsertPayload {
  name: string
  type: LibraryType
  groupingMode: GroupingMode
  defaultStorageType: StorageType
  watchPath: string | null
  watchPaths?: string[]
  deleteSourceAfterIngest: boolean
  defaultReadDirection?: ReadDirection
  defaultPageSize?: PageSize
  defaultFirstPageSingle?: boolean
}

export interface ScanFileResult {
  fileName: string
  sourcePath: string
  reason: string | null
}

export interface LibraryScanReport {
  libraryId: number
  processedCount: number
  newSeriesCount: number
  registered: {
    fileName: string
    sourcePath: string
    seriesId: number
    seriesTitle: string
    chapterId: number
    chapterTitle: string
    newSeries: boolean
  }[]
  duplicates: ScanFileResult[]
  failures: ScanFileResult[]
}

export interface SourceCleanupTarget {
  fileName: string
  sourcePath: string
  size: number
  status: 'READY' | 'AFTER_INGEST'
}

export interface ReaderSettingsUpsertPayload {
  scopeType: ReaderScopeType
  scopeId: number
  isPublic?: boolean
  deviceKey?: ReaderDeviceKey
  readDirection?: ReadDirection | null
  pageSize?: PageSize | null
  firstPageSingle?: boolean | null
  pageEffect?: PageEffect | null
  webtoonSideMargin?: number | null
  fitMode?: PageFitMode | null
  backgroundTheme?: string | null
  brightness?: number | null
  contrast?: number | null
  gutter?: number | null
  autoHideMs?: number | null
}

export interface GDriveStatusResponse {
  connected: boolean
  configured?: boolean
  email?: string | null
  usedBytes: number
  totalBytes: number
  rootFolderId?: string | null
  rootFolderName?: string | null
  oauthStatus?: 'PRODUCTION' | 'TESTING' | 'DISCONNECTED'
  gdriveChapterCount?: number
}

export interface GDriveConfigResponse {
  clientId: string
  hasClientSecret?: boolean
  clientSecretMasked?: string | null
  redirectUri?: string | null
  configured?: boolean
  rootFolderId?: string | null
  rootFolderName?: string | null
}

export interface GDriveConfigSavePayload {
  clientId: string
  clientSecret?: string
  redirectUri?: string
}

export interface GDriveTestResponse {
  success: boolean
  message?: string | null
  error?: string | null
  email?: string | null
  usedBytes?: number
  totalBytes?: number
  freeBytes?: number
}

export interface GDriveFolder {
  id: string
  name: string
}

export interface GDriveFolderSelectPayload {
  folderId?: string | null
  folderName?: string | null
}

export interface GDriveFolderSelectResponse {
  folderId?: string
  folderName?: string
  rootFolderId?: string | null
  rootFolderName?: string | null
}

export interface CacheStatusResponse {
  usedBytes: number
  maxBytes: number
  cachedChapterCount: number
  highWatermarkPercent: number
  lowWatermarkPercent: number
  ttlDays?: number
  completedRetentionHours?: number
}

export interface BackupItem {
  id: string
  filename: string
  sizeBytes: number
  createdAt: string
  storageType: StorageType
  status: 'COMPLETED' | 'RUNNING' | 'FAILED'
}

export type ChapterDownloadStatus = 'IDLE' | 'DOWNLOADING' | 'DECRYPTING' | 'READY' | 'FAILED'

export interface DownloadStatusResponse {
  chapterId: number
  status: ChapterDownloadStatus
  downloadedBytes: number
  totalBytes: number
  percent: number
  bytesPerSecond?: number
  message?: string | null
}

export interface DirectoryEntry {
  name: string
  path: string
}

export interface DirectoryBrowseResponse {
  currentPath: string
  parentPath: string | null
  rootPath: string
  directories: DirectoryEntry[]
}

export interface BatchReadResponse {
  updatedCount: number
  seriesId: number
}

export interface ReadingListSummary {
  id: number
  name: string
  description: string | null
  itemCount: number
  completedCount: number
  coverPath: string | null
  createdAt: string
  updatedAt: string
}

export interface ReadingListItem {
  itemId: number
  sortOrder: number
  chapter: Chapter
  seriesId: number
  seriesTitle: string
  volumeName: string | null
  progress: ReadingProgress | null
}

export interface ReadingListDetail {
  id: number
  name: string
  description: string | null
  itemCount: number
  completedCount: number
  resumeChapterId: number | null
  items: ReadingListItem[]
  createdAt: string
  updatedAt: string
}

export type ReadStatusFilter = 'ALL' | 'UNREAD' | 'READING' | 'COMPLETED'

export interface SmartFilterCriteria {
  creator?: string | null
  libraryId?: number | null
  query?: string | null
  statuses?: PublicationStatus[]
  ageRatings?: AgeRating[]
  tags?: string[]
  readStatus?: ReadStatusFilter
  cacheOnly?: boolean
  sort?: 'recent' | 'title' | 'progress'
}

export interface SmartFilterItem {
  id: number
  name: string
  criteria: SmartFilterCriteria
  pinned: boolean
  sortOrder: number
  createdAt: string
  updatedAt: string
}

export interface CustomShelf {
  smartFilterId: number
  name: string
  totalCount: number
  items: Series[]
}
