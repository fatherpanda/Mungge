<script setup lang="ts">
import { t } from '@/i18n'
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import SeriesSettingsModal from '@/components/SeriesSettingsModal.vue'
import ConfirmModal from '@/components/ConfirmModal.vue'
import SeriesMetadataModal from '@/components/series/SeriesMetadataModal.vue'
import SeriesCollectionModal from '@/components/series/SeriesCollectionModal.vue'
import SeriesReadingListModal from '@/components/series/SeriesReadingListModal.vue'
import ChapterImportDialog from '@/components/series/ChapterImportDialog.vue'
import ChapterFileActions from '@/components/series/ChapterFileActions.vue'
import type { ImportAction } from '@/api/chapterImports'
import AppIcon from '@/components/AppIcon.vue'
import {
  addReadingListItems,
  addSeriesToCollection,
  addWantToRead,
  createCollection,
  createReadingList,
  deleteChapter,
  deleteSeries,
  getCollections,
  getCoverImageUrl,
  getReadingLists,
  getSeriesDetail,
  getWantToReadStatus,
  markChapterRead,
  markChapterUnread,
  markPreviousChaptersRead,
  markSeriesRead,
  markSeriesUnread,
  markVolumeRead,
  markVolumeUnread,
  removeSeriesFromCollection,
  removeWantToRead,
  setChapterPin,
  updateSeries,
  uploadSeriesCover,
  type CollectionItem,
  type ReadingListSummary,
  type SeriesUpdatePayload,
} from '@/api/library'
import { deleteReaderSettings, saveReaderSettings } from '@/api/reader'
import { useChapterDownloadPolling } from '@/composables/useChapterDownloadPolling'
import { useAuthStore } from '@/stores/auth'
import { extractApiErrorMessage, isRequestCanceled } from '@/utils/error'
import type { Chapter, PublicationStatus, ResolvedReaderSettings, Series, Volume } from '@/types/models'

const DETAIL_VIEW_KEY = 'manhwa-cloud-detail-view'

const route = useRoute()
const router = useRouter()
const authStore = useAuthStore()

const series = ref<Series | null>(null)
const volumes = ref<Volume[]>([])
const chapters = ref<Chapter[]>([])
const seriesSettings = ref<Partial<ResolvedReaderSettings>>({})
const settingsModalOpen = ref(false)
const savingSettings = ref(false)
const loading = ref(false)
const errorMessage = ref<string | null>(null)
const noticeMessage = ref<string | null>(null)
const activeTab = ref<'storyline' | 'chapters'>('storyline')
const detailViewMode = ref<'grid' | 'list'>('grid')
const collapsedVolumeIds = ref<number[]>([])
const ambientColors = ref<{ primary: string; secondary: string } | null>(null)
const pinningChapterId = ref<number | null>(null)
const pinDownloadPolling = useChapterDownloadPolling()
const isWantToRead = ref(false)
const collections = ref<CollectionItem[]>([])
const showCollectionModal = ref(false)
const readingLists = ref<ReadingListSummary[]>([])
const readingListTarget = ref<{ type: 'series' } | { type: 'chapter'; chapter: Chapter } | null>(null)
const loadingReadingLists = ref(false)
const savingReadingList = ref(false)
const batchReadBusy = ref(false)
const busyChapterId = ref<number | null>(null)
const busyVolumeId = ref<number | null>(null)
const showEditModal = ref(false)
const savingMetadata = ref(false)
const uploadingCover = ref(false)
const coverUploadError = ref<string | null>(null)
const deleteTarget = ref<{ type: 'series' } | { type: 'chapter'; chapter: Chapter } | null>(null)
const deleteRemoteFiles = ref(false)
const deletingItem = ref(false)
let detailAbortController: AbortController | null = null
let detailRequestSeq = 0

const importDialog = ref<{ action: ImportAction; chapter?: Chapter; files?: File[]; volume?: number }>()
const droppingFiles = ref(false)

function openImport(action: ImportAction, chapter?: Chapter, files?: File[], volume?: number): void {
  if (!authStore.isAdmin || !series.value) return
  importDialog.value = { action, chapter, files, volume }
}

function acceptFileDrag(event: DragEvent): void {
  if (!authStore.isAdmin || !series.value || importDialog.value || !event.dataTransfer?.types.includes('Files')) return
  event.preventDefault()
  droppingFiles.value = true
}

function leaveFileDrag(event: DragEvent): void {
  const target = event.currentTarget as HTMLElement
  if (!(event.relatedTarget instanceof Node) || !target.contains(event.relatedTarget)) droppingFiles.value = false
}

function dropArchive(event: DragEvent, volumeId?: number): void {
  if (!authStore.isAdmin || !event.dataTransfer?.files.length) return
  event.preventDefault()
  event.stopPropagation()
  droppingFiles.value = false
  openImport('ADD', undefined, Array.from(event.dataTransfer.files),
    volumes.value.find(volume => volume.id === volumeId)?.volumeNumber)
}

const readingListTargetLabel = computed(() => {
  if (!readingListTarget.value || !series.value) return ''
  return readingListTarget.value.type === 'series'
    ? t('series.allChaptersTitle', { title: series.value.title })
    : readingListTarget.value.chapter.title
})

const deleteModalTitle = computed(() => {
  if (!deleteTarget.value || !series.value) return ''
  return deleteTarget.value.type === 'series'
    ? t('series.confirmTitleDeletion', { title: series.value.title })
    : t('series.confirmChapterDeletion', { title: deleteTarget.value.chapter.title })
})

const seriesId = computed(() => Number(route.params.id))

const settingsSummary = computed(() => {
  const dir = seriesSettings.value.readDirection ?? 'RTL'
  if (dir === 'TB') {
    return t('series.webtoonSummary', { sideMargin: seriesSettings.value.webtoonSideMargin ?? 0 })
  }
  const ps = seriesSettings.value.pageSize ?? 2
  return `${dir} · ${ps}P`
})

const resumeChapter = computed<Chapter | null>(() => {
  if (chapters.value.length === 0) return null
  const inProgress = chapters.value.find(
    (c) => c.progress && c.progress.currentPage > 1 && !c.progress.isCompleted,
  )
  if (inProgress) return inProgress
  const firstUnread = chapters.value.find((c) => !c.progress?.isCompleted)
  return firstUnread ?? chapters.value[0]
})

const groupedVolumes = computed(() => {
  if (volumes.value.length === 0) {
    return [{ id: 0, name: t('series.allVolumesChapters'), chapters: chapters.value }]
  }
  return volumes.value.map((vol) => ({
    id: vol.id,
    name: vol.name || t('series.volumeNumber', { volumeNumber: vol.volumeNumber }),
    chapters: chapters.value.filter((ch) => ch.volumeId === vol.id),
  }))
})

const orderedChapters = computed(() => groupedVolumes.value.flatMap((v) => v.chapters))

const overallProgressPercent = computed(() => {
  const total = chapters.value.reduce((acc, ch) => acc + (ch.totalPages || 0), 0)
  if (total <= 0) return 0
  const read = chapters.value.reduce((acc, ch) => {
    if (ch.progress?.isCompleted) return acc + (ch.totalPages || 0)
    return acc + Math.min(ch.totalPages || 0, ch.progress?.currentPage ?? 0)
  }, 0)
  return Math.min(100, Math.round((read / total) * 100))
})

const totalFileSize = computed(() =>
  chapters.value.reduce((acc, ch) => acc + (ch.fileSize || 0), 0),
)

const allSeriesChaptersCompleted = computed(
  () => chapters.value.length > 0 && chapters.value.every((c) => c.progress?.isCompleted),
)

const estimatedReadTime = computed(() => {
  const pages = series.value?.totalPages ?? 0
  if (pages <= 0) return t('series.lessThanMinute')
  const totalMinutes = Math.max(1, Math.round(pages / 3))
  if (totalMinutes < 60) return t('series.minutes', { totalMinutes })
  const hours = Math.round(totalMinutes / 60)
  return t('series.hours', { hours })
})

function formatPublicationStatus(status?: PublicationStatus): string {
  if (status === 'ONGOING') return t('metadata.ongoing')
  if (status === 'COMPLETED') return t('metadata.completed')
  if (status === 'HIATUS') return t('metadata.hiatus')
  return status || '-'
}

function formatAgeRatingBadge(rating?: string): string {
  if (rating === 'EVERYONE') return 'ALL'
  if (rating === 'TEEN') return '12+'
  if (rating === 'MATURE') return '15+'
  if (rating === 'ADULT') return '19+'
  return rating || 'ALL'
}

function setDetailViewMode(mode: 'grid' | 'list'): void {
  detailViewMode.value = mode
  try {
    localStorage.setItem(DETAIL_VIEW_KEY, mode)
  } catch {
    // 무시
  }
}

function toggleVolumeCollapse(volumeId: number): void {
  if (collapsedVolumeIds.value.includes(volumeId)) {
    collapsedVolumeIds.value = collapsedVolumeIds.value.filter((id) => id !== volumeId)
  } else {
    collapsedVolumeIds.value = [...collapsedVolumeIds.value, volumeId]
  }
}

function formatFileSize(bytes: number): string {
  if (!bytes || bytes <= 0) return '0 MB'
  return `${(bytes / (1024 * 1024)).toFixed(1)} MB`
}

function getChapterProgressPercent(chapter: Chapter): number {
  if (!chapter.totalPages || chapter.totalPages <= 0) return 0
  if (chapter.progress?.isCompleted) return 100
  const current = chapter.progress?.currentPage ?? 0
  return Math.min(100, Math.round((current / chapter.totalPages) * 100))
}

function isChapterUnread(chapter: Chapter): boolean {
  return !chapter.progress?.isCompleted && (chapter.progress?.currentPage ?? 0) <= 1
}

function isVolumeCompleted(volChapters: Chapter[]): boolean {
  return volChapters.length > 0 && volChapters.every((ch) => ch.progress?.isCompleted)
}

function canMarkPreviousRead(chapter: Chapter): boolean {
  const idx = orderedChapters.value.findIndex((c) => c.id === chapter.id)
  if (idx <= 0) return false
  return (
    !chapter.progress?.isCompleted ||
    orderedChapters.value.slice(0, idx).some((c) => !c.progress?.isCompleted)
  )
}

async function toggleSeriesRead(): Promise<void> {
  if (batchReadBusy.value || !series.value || chapters.value.length === 0) return
  batchReadBusy.value = true
  errorMessage.value = null
  const markingUnread = allSeriesChaptersCompleted.value
  try {
    const res = markingUnread
      ? await markSeriesUnread(series.value.id)
      : await markSeriesRead(series.value.id)
    await loadDetail(true)
    noticeMessage.value = markingUnread
      ? t('series.markedTheWholeSeriesAsUnreadChapters', { updatedCount: res.updatedCount }, res.updatedCount)
      : t('series.markedTheWholeSeriesAsReadChapters', { updatedCount: res.updatedCount }, res.updatedCount)
  } catch {
    errorMessage.value = t('series.couldNotChangeTheSeriesReadingStatus')
  } finally {
    batchReadBusy.value = false
  }
}

async function toggleVolumeRead(volumeId: number, volChapters: Chapter[]): Promise<void> {
  if (busyVolumeId.value === volumeId || volumeId <= 0 || volChapters.length === 0) return
  busyVolumeId.value = volumeId
  errorMessage.value = null
  const markingUnread = isVolumeCompleted(volChapters)
  try {
    const res = markingUnread
      ? await markVolumeUnread(volumeId)
      : await markVolumeRead(volumeId)
    await loadDetail(true)
    noticeMessage.value = markingUnread
      ? t('series.markedTheSelectedVolumeAsUnreadChapters', { updatedCount: res.updatedCount }, res.updatedCount)
      : t('series.markedTheSelectedVolumeAsReadChapters', { updatedCount: res.updatedCount }, res.updatedCount)
  } catch {
    errorMessage.value = t('series.couldNotChangeTheVolumeReadingStatus')
  } finally {
    busyVolumeId.value = null
  }
}

async function toggleChapterRead(chapter: Chapter): Promise<void> {
  if (busyChapterId.value === chapter.id) return
  busyChapterId.value = chapter.id
  errorMessage.value = null
  const markingUnread = Boolean(chapter.progress?.isCompleted)
  try {
    if (markingUnread) {
      await markChapterUnread(chapter.id)
    } else {
      await markChapterRead(chapter.id)
    }
    await loadDetail(true)
    noticeMessage.value = markingUnread
      ? t('series.markedAsUnread', { title: chapter.title })
      : t('series.markedAsRead', { title: chapter.title })
  } catch {
    errorMessage.value = t('series.couldNotChangeTheChapterReadingStatus')
  } finally {
    busyChapterId.value = null
  }
}

async function handleMarkPreviousRead(chapter: Chapter): Promise<void> {
  if (busyChapterId.value === chapter.id) return
  busyChapterId.value = chapter.id
  errorMessage.value = null
  try {
    const res = await markPreviousChaptersRead(chapter.id)
    await loadDetail(true)
    noticeMessage.value = t('series.markedChaptersThroughAsRead', { title: chapter.title, updatedCount: res.updatedCount }, res.updatedCount)
  } catch {
    errorMessage.value = t('series.couldNotMarkEarlierChaptersAsRead')
  } finally {
    busyChapterId.value = null
  }
}

function pickRegionColor(
  data: Uint8ClampedArray,
  width: number,
  height: number,
  xStart: number,
  xEnd: number,
): string {
  let rSum = 0
  let gSum = 0
  let bSum = 0
  let weightSum = 0

  for (let y = 0; y < height; y++) {
    for (let x = xStart; x < xEnd; x++) {
      const idx = (y * width + x) * 4
      const r = data[idx]
      const g = data[idx + 1]
      const b = data[idx + 2]
      const a = data[idx + 3]
      if (a < 128) continue

      const max = Math.max(r, g, b)
      const min = Math.min(r, g, b)
      const saturation = max === 0 ? 0 : (max - min) / max
      const brightness = max / 255

      // Skip nearly pure black/white pixels when possible; favor colorful pixels
      if (brightness < 0.08 || brightness > 0.96) continue
      const weight = 0.25 + saturation * 1.5
      rSum += r * weight
      gSum += g * weight
      bSum += b * weight
      weightSum += weight
    }
  }

  if (weightSum <= 0) {
    return '45, 75, 110'
  }
  const r = Math.round(rSum / weightSum)
  const g = Math.round(gSum / weightSum)
  const b = Math.round(bSum / weightSum)
  return `${r}, ${g}, ${b}`
}

function extractCoverColors(event: Event): void {
  const img = event.target as HTMLImageElement | null
  if (!img || !img.naturalWidth || !img.naturalHeight) return
  try {
    const w = 24
    const h = 36
    const canvas = document.createElement('canvas')
    canvas.width = w
    canvas.height = h
    const ctx = canvas.getContext('2d', { willReadFrequently: true })
    if (!ctx) return
    ctx.drawImage(img, 0, 0, w, h)
    const { data } = ctx.getImageData(0, 0, w, h)
    const primary = pickRegionColor(data, w, h, 0, Math.floor(w / 2))
    const secondary = pickRegionColor(data, w, h, Math.floor(w / 2), w)
    ambientColors.value = { primary, secondary }
  } catch {
    ambientColors.value = null
  }
}

const ambientBackdropStyle = computed(() => {
  if (!ambientColors.value) return {}
  const { primary, secondary } = ambientColors.value
  return {
    background: `
      radial-gradient(ellipse 65% 55% at 15% 22%, rgba(${primary}, 0.45), transparent 72%),
      radial-gradient(ellipse 60% 55% at 85% 28%, rgba(${secondary}, 0.36), transparent 72%),
      linear-gradient(to bottom, transparent 45%, var(--background) 100%)
    `,
  }
})

function openChapter(chapter: Chapter): void {
  void router.push(`/reader/${chapter.id}`)
}

async function toggleChapterPin(chapter: Chapter): Promise<void> {
  if (!authStore.isAdmin || pinningChapterId.value === chapter.id) return
  pinningChapterId.value = chapter.id
  errorMessage.value = null
  const nextPinned = !chapter.isPinned
  if (nextPinned) {
    pinDownloadPolling.reset()
    pinDownloadPolling.start(chapter.id, {
      intervalMs: 400,
      immediate: true,
    })
  }
  try {
    const updated = await setChapterPin(chapter.id, nextPinned)
    chapters.value = chapters.value.map((ch) =>
      ch.id === chapter.id ? { ...ch, ...updated } : ch,
    )
    noticeMessage.value = nextPinned
      ? t('series.pinnedForPermanentOfflineAccess', { title: chapter.title })
      : t('series.unpinnedTheRegularCachePolicyNowApplies', { title: chapter.title })
  } catch {
    errorMessage.value = t('series.couldNotChangeOfflineStorageSettings')
  } finally {
    pinDownloadPolling.stop()
    pinDownloadPolling.reset()
    pinningChapterId.value = null
  }
}

function getHardIconTitle(chapter: Chapter): string {
  if (chapter.isPinned) return t('series.pinnedForOfflineAccessClickToUnpin')
  if (chapter.isCached) return t('series.temporarilyCachedClickToKeepOffline')
  return t('series.cloudOnlyClickToDownloadAndKeepOffline')
}

async function loadDetail(silent = false): Promise<void> {
  if (!Number.isFinite(seriesId.value)) return
  detailAbortController?.abort()
  const controller = new AbortController()
  detailAbortController = controller
  const seq = ++detailRequestSeq
  if (!silent) {
    loading.value = true
  }
  errorMessage.value = null
  try {
    const [data, wantStatus] = await Promise.all([
      getSeriesDetail(seriesId.value, { signal: controller.signal }),
      getWantToReadStatus(seriesId.value, { signal: controller.signal }).catch(() => false),
    ])
    if (seq !== detailRequestSeq || controller.signal.aborted) return
    series.value = data.series
    volumes.value = data.volumes
    chapters.value = data.chapters
    seriesSettings.value = data.settings ?? {}
    isWantToRead.value = wantStatus
  } catch (err) {
    if (seq !== detailRequestSeq || controller.signal.aborted || isRequestCanceled(err)) return
    errorMessage.value = t('series.couldNotLoadSeriesDetails')
  } finally {
    if (detailAbortController === controller) {
      detailAbortController = null
    }
    if (!silent && seq === detailRequestSeq) {
      loading.value = false
    }
  }
}

function openEditModal(): void {
  if (!series.value) return
  coverUploadError.value = null
  showEditModal.value = true
}

async function handleUploadSeriesCover(file: File): Promise<void> {
  if (!series.value || uploadingCover.value) return
  uploadingCover.value = true
  coverUploadError.value = null
  errorMessage.value = null
  try {
    const updated = await uploadSeriesCover(series.value.id, file)
    series.value = {
      ...series.value,
      ...updated,
      coverLocked: updated.coverLocked ?? true,
      updatedAt: updated.updatedAt ?? new Date().toISOString(),
    }
    noticeMessage.value = t('seriesMetadata.coverUploaded')
  } catch (err) {
    coverUploadError.value = extractApiErrorMessage(err, t('seriesMetadata.couldNotUploadCover'))
  } finally {
    uploadingCover.value = false
  }
}

async function handleSaveMetadata(payload: SeriesUpdatePayload): Promise<void> {
  if (!series.value || !payload.title.trim()) return
  savingMetadata.value = true
  errorMessage.value = null
  try {
    const updated = await updateSeries(series.value.id, payload)
    series.value = { ...series.value, ...updated }
    showEditModal.value = false
    noticeMessage.value = t('series.titleMetadataUpdated')
  } catch {
    errorMessage.value = t('series.couldNotUpdateTitleMetadata')
  } finally {
    savingMetadata.value = false
  }
}

function handleDeleteSeries(): void {
  if (!series.value) return
  deleteRemoteFiles.value = false
  deleteTarget.value = { type: 'series' }
}

function handleDeleteChapter(chapter: Chapter): void {
  deleteRemoteFiles.value = false
  deleteTarget.value = { type: 'chapter', chapter }
}

async function confirmDelete(): Promise<void> {
  if (!deleteTarget.value) return
  deletingItem.value = true
  errorMessage.value = null
  try {
    if (deleteTarget.value.type === 'series') {
      if (!series.value) return
      await deleteSeries(series.value.id, deleteRemoteFiles.value)
      deleteTarget.value = null
      void router.push('/library')
    } else {
      const targetChapter = deleteTarget.value.chapter
      await deleteChapter(targetChapter.id, deleteRemoteFiles.value)
      chapters.value = chapters.value.filter((ch) => ch.id !== targetChapter.id)
      deleteTarget.value = null
      noticeMessage.value = t('series.chapterWasDeleted', { title: targetChapter.title })
    }
  } catch {
    errorMessage.value = t('series.couldNotDeleteTheItem')
  } finally {
    deletingItem.value = false
  }
}

async function toggleWantToRead(): Promise<void> {
  if (!series.value) return
  try {
    if (isWantToRead.value) {
      await removeWantToRead(series.value.id)
      isWantToRead.value = false
    } else {
      await addWantToRead(series.value.id)
      isWantToRead.value = true
    }
  } catch {
    errorMessage.value = t('series.couldNotUpdateYourWantToReadList')
  }
}

async function openCollectionModal(): Promise<void> {
  try {
    collections.value = await getCollections()
    showCollectionModal.value = true
  } catch {
    errorMessage.value = t('series.couldNotLoadCollections')
  }
}

function isInCollection(col: CollectionItem): boolean {
  return series.value ? col.series.some((s) => s.id === series.value!.id) : false
}

async function toggleCollectionMembership(col: CollectionItem): Promise<void> {
  if (!series.value) return
  try {
    const updated = isInCollection(col)
      ? await removeSeriesFromCollection(col.id, series.value.id)
      : await addSeriesToCollection(col.id, series.value.id)
    collections.value = collections.value.map((c) => (c.id === updated.id ? updated : c))
  } catch {
    errorMessage.value = t('series.couldNotUpdateTheCollections')
  }
}

async function handleCreateAndAddCollection(name: string): Promise<void> {
  const trimmed = name.trim()
  if (!trimmed || !series.value) return
  try {
    const created = await createCollection(trimmed)
    const updated = await addSeriesToCollection(created.id, series.value.id)
    collections.value = [...collections.value, updated]
  } catch {
    errorMessage.value = t('collections.couldNotCreateTheCollection')
  }
}

async function openReadingListModal(
  target: { type: 'series' } | { type: 'chapter'; chapter: Chapter },
): Promise<void> {
  if (loadingReadingLists.value) return
  loadingReadingLists.value = true
  errorMessage.value = null
  try {
    readingLists.value = await getReadingLists()
    readingListTarget.value = target
  } catch {
    errorMessage.value = t('series.couldNotLoadReadingLists')
  } finally {
    loadingReadingLists.value = false
  }
}

async function handleAddToReadingList(list: ReadingListSummary): Promise<void> {
  if (!series.value || !readingListTarget.value || savingReadingList.value) return
  savingReadingList.value = true
  errorMessage.value = null
  try {
    const target = readingListTarget.value
    const payload =
      target.type === 'series'
        ? { seriesId: series.value.id }
        : { chapterIds: [target.chapter.id] }
    const detail = await addReadingListItems(list.id, payload)
    readingLists.value = readingLists.value.map((item) =>
      item.id === detail.id ? { ...item, itemCount: detail.itemCount } : item,
    )
    readingListTarget.value = null
    noticeMessage.value =
      target.type === 'series'
        ? t('series.seriesAddedToReadingList', { title: series.value.title, name: list.name })
        : t('series.chapterAddedToReadingList', { title: target.chapter.title, name: list.name })
  } catch {
    errorMessage.value = t('series.couldNotAddToTheReadingList')
  } finally {
    savingReadingList.value = false
  }
}

async function handleCreateAndAddReadingList(name: string): Promise<void> {
  const trimmed = name.trim()
  if (!trimmed || !series.value || !readingListTarget.value || savingReadingList.value) return
  savingReadingList.value = true
  errorMessage.value = null
  try {
    const target = readingListTarget.value
    const created = await createReadingList({ name: trimmed })
    const payload =
      target.type === 'series'
        ? { seriesId: series.value.id }
        : { chapterIds: [target.chapter.id] }
    const detail = await addReadingListItems(created.id, payload)
    readingLists.value = [{ ...created, itemCount: detail.itemCount }, ...readingLists.value]
    readingListTarget.value = null
    noticeMessage.value = t('series.createdTheReadingListAndAddedTheItem', { name: created.name })
  } catch {
    errorMessage.value = t('series.couldNotCreateTheReadingList')
  } finally {
    savingReadingList.value = false
  }
}

async function handleSaveSeriesSettings(payload: Partial<ResolvedReaderSettings>): Promise<void> {
  if (!series.value) return
  savingSettings.value = true
  try {
    await saveReaderSettings({
      scopeType: 'SERIES',
      scopeId: series.value.id,
      readDirection: payload.readDirection ?? null,
      pageSize: payload.pageSize ?? null,
      fitMode: payload.fitMode,
      webtoonSideMargin: payload.webtoonSideMargin,
      pageEffect: payload.pageEffect ?? null,
    })
    seriesSettings.value = { ...seriesSettings.value, ...payload }
    settingsModalOpen.value = false
    noticeMessage.value = t('series.savedDefaultSeriesDisplaySettings')
  } catch {
    errorMessage.value = t('series.couldNotSaveSeriesDisplaySettings')
  } finally {
    savingSettings.value = false
  }
}

async function handleResetSeriesSettings(): Promise<void> {
  if (!series.value) return
  savingSettings.value = true
  try {
    await deleteReaderSettings({
      scopeType: 'SERIES',
      scopeId: series.value.id,
    })
    settingsModalOpen.value = false
    await loadDetail(true)
    noticeMessage.value = t('series.resetTheSeriesDisplaySettingsToTheLibrary')
  } catch {
    errorMessage.value = t('series.couldNotResetDisplaySettings')
  } finally {
    savingSettings.value = false
  }
}

watch(seriesId, () => {
  importDialog.value = undefined
  droppingFiles.value = false
  ambientColors.value = null
  void loadDetail()
})

onMounted(() => {
  try {
    const saved = localStorage.getItem(DETAIL_VIEW_KEY)
    if (saved === 'grid' || saved === 'list') {
      detailViewMode.value = saved
    }
  } catch {
    // 무시
  }
  void loadDetail()
})

onUnmounted(() => {
  detailAbortController?.abort()
  detailAbortController = null
})
</script>

<template>
  <section class="relative space-y-6" @dragover="acceptFileDrag" @dragleave="leaveFileDrag" @drop="dropArchive($event)">
    <div v-if="droppingFiles" class="pointer-events-none fixed inset-4 z-40 grid place-items-center rounded-lg border-2 border-dashed border-[var(--primary)] bg-[var(--card)]/90">
      <span>{{ t('imports.dropOnSeries', { title: series?.title }) }}</span>
    </div>
    <!-- Kavita Ambient Extracted-Color Backdrop -->
    <div
      v-if="series && ambientColors"
      aria-hidden="true"
      class="pointer-events-none select-none fixed inset-x-0 top-0 h-[480px] -z-10 transition-opacity duration-500"
      :style="ambientBackdropStyle"
    />

    <!-- Top Breadcrumb -->
    <div class="flex items-center justify-between text-[var(--text-xs)]">
      <RouterLink to="/library" class="text-[var(--muted-foreground)] hover:text-[var(--foreground)] transition-colors">
        {{ t('series.backToLibrary') }}
      </RouterLink>
    </div>

    <div
      v-if="pinningChapterId !== null && pinDownloadPolling.status.value && pinDownloadPolling.status.value.status === 'DOWNLOADING'"
      class="p-3 rounded-[var(--radius-md)] border border-[var(--border)] bg-[var(--card)] space-y-1.5 text-[var(--text-xs)]"
    >
      <div class="flex items-center justify-between gap-2">
        <span class="font-medium">{{ t('series.downloadingFromGoogleDriveToLocalStorage') }}</span>
        <span class="font-mono-code tabular-nums text-[var(--muted-foreground)]">
          {{ pinDownloadPolling.status.value.percent }}%
        </span>
      </div>
      <div class="w-full h-1.5 rounded-full bg-[var(--bg-subtle)] overflow-hidden">
        <div
          class="h-full bg-[var(--primary)] transition-all duration-300"
          :style="{ width: `${pinDownloadPolling.status.value.percent}%` }"
        />
      </div>
    </div>

    <div
      v-if="noticeMessage"
      class="p-3 rounded-[var(--radius-md)] border text-[var(--text-xs)] flex items-center justify-between"
      style="
        background-color: var(--success-subtle);
        border-color: var(--success-border);
        color: var(--success-foreground);
      "
    >
      <span>{{ noticeMessage }}</span>
      <button
        type="button"
        class="p-1 rounded-[var(--radius-sm)] hover:bg-black/10 shrink-0"
        :title="t('common.close')"
        :aria-label="t('common.close')"
        @click="noticeMessage = null"
      >
        <AppIcon name="close" :size="14" />
      </button>
    </div>

    <div
      v-if="errorMessage"
      class="p-3 rounded-[var(--radius-md)] border text-[var(--text-xs)]"
      style="
        background-color: var(--danger-subtle);
        border-color: var(--danger-border);
        color: var(--danger-foreground);
      "
    >
      {{ errorMessage }}
    </div>

    <!-- Kavita-style Hero Section (Borderless, Clean Poster + Metadata Grid) -->
    <div v-if="series" class="grid grid-cols-1 md:grid-cols-[200px_1fr] gap-6 items-start">
      <!-- Poster Cover -->
      <div class="w-44 md:w-[200px] mx-auto md:mx-0 cover-ratio rounded-[var(--radius-md)] overflow-hidden bg-[var(--bg-subtle)] border border-[var(--border)] shadow-lg shrink-0">
        <img
          v-if="getCoverImageUrl(series.coverPath, series.updatedAt)"
          :src="getCoverImageUrl(series.coverPath, series.updatedAt)!"
          :alt="series.title"
          class="w-full h-full object-cover"
          @load="extractCoverColors"
        />
        <div v-else class="w-full h-full flex items-center justify-center p-3 text-center text-[var(--text-xs)] text-[var(--muted-foreground)]">
          {{ series.title }}
        </div>
      </div>

      <!-- Right Info Column -->
      <div class="space-y-4 min-w-0">
        <div class="space-y-2">
          <h1 class="text-[var(--text-xl)] sm:text-[var(--text-2xl)] font-bold leading-tight">
            {{ series.title }}
          </h1>

          <!-- Quick Meta Chips (Age Rating · Pages · Read Time · Size) -->
          <div class="flex flex-wrap items-center gap-3 text-[var(--text-xs)] text-[var(--muted-foreground)]">
            <span class="px-1.5 py-0.5 rounded-[var(--radius-sm)] border border-[var(--border)] bg-[var(--card)]/80 text-[var(--foreground)] font-semibold text-[var(--text-2xs)]">
              {{ formatAgeRatingBadge(series.ageRating) }}
            </span>
            <span class="inline-flex items-center gap-1 tabular-nums">
              <svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" class="w-3.5 h-3.5">
                <path d="M4 19.5v-15A2.5 2.5 0 0 1 6.5 2H20v20H6.5a2.5 2.5 0 0 1 0-5H20" />
              </svg>
              {{ t('series.pageCount', { totalPages: series.totalPages }, series.totalPages) }}
            </span>
            <span class="inline-flex items-center gap-1 tabular-nums">
              <svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" class="w-3.5 h-3.5">
                <circle cx="12" cy="12" r="10" />
                <polyline points="12 6 12 12 16 14" />
              </svg>
              {{ estimatedReadTime }}
            </span>
            <span class="tabular-nums">{{ formatFileSize(totalFileSize) }}</span>
          </div>
        </div>

        <!-- Action Toolbar -->
        <div class="flex flex-wrap items-center gap-2 text-[var(--text-xs)]">
          <button
            v-if="resumeChapter"
            type="button"
            class="h-9 px-4 rounded-[var(--radius-sm)] bg-[var(--primary)] hover:bg-[var(--primary-hover)] text-[var(--primary-foreground)] font-semibold inline-flex items-center gap-2 transition-colors"
            @click="openChapter(resumeChapter)"
          >
            <svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 24 24" fill="currentColor" class="w-4 h-4">
              <path d="M8 5.14v14l11-7-11-7z" />
            </svg>
            <span>{{ resumeChapter.progress && resumeChapter.progress.currentPage > 1 ? t('series.continueReading') : t('series.read') }}</span>
          </button>

          <button
            type="button"
            class="h-9 px-3 rounded-[var(--radius-sm)] border border-[var(--border)] bg-[var(--card)]/80 hover:bg-[var(--card-hover)] font-medium inline-flex items-center gap-1.5 transition-colors"
            :title="t('seriesSettings.defaultSeriesDisplaySettings')"
            @click="settingsModalOpen = true"
          >
            <svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" class="w-3.5 h-3.5">
              <path d="M12.22 2h-.44a2 2 0 0 0-2 2v.18a2 2 0 0 1-1 1.73l-.43.25a2 2 0 0 1-2 0l-.15-.08a2 2 0 0 0-2.73.73l-.22.38a2 2 0 0 0 .73 2.73l.15.1a2 2 0 0 1 1 1.72v.51a2 2 0 0 1-1 1.74l-.15.09a2 2 0 0 0-.73 2.73l.22.38a2 2 0 0 0 2.73.73l.15-.08a2 2 0 0 1 2 0l.43.25a2 2 0 0 1 1 1.73V20a2 2 0 0 0 2 2h.44a2 2 0 0 0 2-2v-.18a2 2 0 0 1 1-1.73l.43-.25a2 2 0 0 1 2 0l.15.08a2 2 0 0 0 2.73-.73l.22-.39a2 2 0 0 0-.73-2.73l-.15-.08a2 2 0 0 1-1-1.74v-.5a2 2 0 0 1 1-1.74l.15-.09a2 2 0 0 0 .73-2.73l-.22-.38a2 2 0 0 0-2.73-.73l-.15.08a2 2 0 0 1-2 0l-.43-.25a2 2 0 0 1-1-1.73V4a2 2 0 0 0-2-2z" />
              <circle cx="12" cy="12" r="3" />
            </svg>
            <span>{{ settingsSummary }}</span>
          </button>

          <button
            type="button"
            class="w-9 h-9 rounded-[var(--radius-sm)] border border-[var(--border)] bg-[var(--card)]/80 hover:bg-[var(--card-hover)] inline-flex items-center justify-center transition-colors"
            :class="isWantToRead ? 'text-[var(--warning-foreground)] border-[var(--warning-border)]' : 'text-[var(--muted-foreground)] hover:text-[var(--foreground)]'"
            :title="t('series.wantToRead')"
            :aria-label="t('series.wantToRead')"
            @click="toggleWantToRead"
          >
            <AppIcon :name="isWantToRead ? 'star-filled' : 'star'" :size="16" />
          </button>

          <button
            type="button"
            class="w-9 h-9 rounded-[var(--radius-sm)] border border-[var(--border)] bg-[var(--card)]/80 hover:bg-[var(--card-hover)] text-[var(--muted-foreground)] hover:text-[var(--foreground)] inline-flex items-center justify-center transition-colors"
            :title="t('series.addToACollection')"
            :aria-label="t('series.addToACollection')"
            @click="openCollectionModal"
          >
            <AppIcon name="folder-plus" :size="16" />
          </button>

          <button
            v-if="chapters.length > 0"
            type="button"
            :disabled="batchReadBusy"
            class="w-9 h-9 rounded-[var(--radius-sm)] border inline-flex items-center justify-center transition-colors disabled:opacity-50"
            :class="
              allSeriesChaptersCompleted
                ? 'border-[var(--success-border)] bg-[var(--success-subtle)] text-[var(--success-foreground)] hover:opacity-90'
                : 'border-[var(--border)] bg-[var(--card)]/80 hover:bg-[var(--card-hover)] text-[var(--muted-foreground)] hover:text-[var(--foreground)]'
            "
            :title="allSeriesChaptersCompleted ? t('series.markSeriesAsUnread') : t('series.markSeriesAsRead')"
            :aria-label="allSeriesChaptersCompleted ? t('series.markSeriesAsUnread') : t('series.markSeriesAsRead')"
            @click="toggleSeriesRead"
          >
            <AppIcon name="check-all" :size="16" />
          </button>

          <button
            type="button"
            class="w-9 h-9 rounded-[var(--radius-sm)] border border-[var(--border)] bg-[var(--card)]/80 hover:bg-[var(--card-hover)] text-[var(--muted-foreground)] hover:text-[var(--foreground)] inline-flex items-center justify-center transition-colors"
            :title="t('series.addToAReadingList')"
            :aria-label="t('series.addToAReadingList')"
            @click="openReadingListModal({ type: 'series' })"
          >
            <AppIcon name="list-plus" :size="16" />
          </button>

          <template v-if="authStore.isAdmin">
            <button type="button" class="rounded border border-[var(--border)] px-2 py-1 text-sm"
              @click="openImport('ADD')">
              {{ t('imports.add') }}
            </button>
            <button
              type="button"
              class="w-9 h-9 rounded-[var(--radius-sm)] border border-[var(--border)] bg-[var(--card)]/80 hover:bg-[var(--card-hover)] text-[var(--muted-foreground)] hover:text-[var(--foreground)] inline-flex items-center justify-center transition-colors"
              :title="t('series.editMetadata')"
              :aria-label="t('series.editMetadata')"
              @click="openEditModal"
            >
              <AppIcon name="edit" :size="15" />
            </button>
            <button
              type="button"
              class="w-9 h-9 rounded-[var(--radius-sm)] border border-[var(--danger-border)] bg-[var(--card)]/80 hover:bg-[var(--danger-subtle)] text-[var(--danger-foreground)] inline-flex items-center justify-center transition-colors"
              :title="t('series.deleteTitle')"
              :aria-label="t('series.deleteTitle')"
              @click="handleDeleteSeries"
            >
              <AppIcon name="trash" :size="15" />
            </button>
          </template>
        </div>

        <!-- 2-Column Metadata Grid (Kavita Style) -->
        <div class="grid grid-cols-2 gap-x-8 gap-y-2.5 max-w-xl pt-1 text-[var(--text-xs)]">
          <div>
            <div class="text-[var(--muted-foreground)] font-medium">{{ t('common.author') }}</div>
            <div class="mt-0.5 text-[var(--foreground)]">{{ series.author || '-' }}</div>
          </div>
          <div>
            <div class="text-[var(--muted-foreground)] font-medium">{{ t('common.publicationStatus') }}</div>
            <div class="mt-0.5 text-[var(--foreground)]">{{ formatPublicationStatus(series.publicationStatus) }}</div>
          </div>
          <div>
            <div class="text-[var(--muted-foreground)] font-medium">{{ t('common.publisher') }}</div>
            <div class="mt-0.5 text-[var(--foreground)]">{{ series.publisher || '-' }}</div>
          </div>
          <div>
            <div class="text-[var(--muted-foreground)] font-medium">{{ t('common.tags') }}</div>
            <div v-if="series.tags && series.tags.length > 0" class="mt-0.5 flex flex-wrap gap-1">
              <span
                v-for="tag in series.tags"
                :key="tag"
                class="px-1.5 py-0.5 rounded-[var(--radius-sm)] bg-[var(--card)] border border-[var(--border)] text-[var(--text-2xs)]"
              >
                {{ tag }}
              </span>
            </div>
            <div v-else class="mt-0.5 text-[var(--foreground)]">-</div>
          </div>
        </div>

        <!-- Overall Progress Bar -->
        <div class="space-y-1 max-w-md pt-1">
          <div class="flex items-center justify-between text-[var(--text-2xs)] text-[var(--muted-foreground)]">
            <span>{{ t('series.overallReadingProgress') }}</span>
            <span class="tabular-nums font-medium text-[var(--foreground)]">{{ overallProgressPercent }}%</span>
          </div>
          <div class="h-1.5 w-full rounded-[var(--radius-full)] bg-[var(--bg-subtle)] overflow-hidden">
            <div
              class="h-full bg-[var(--primary)] transition-[width] duration-200"
              :style="{ width: `${overallProgressPercent}%` }"
            />
          </div>
        </div>
      </div>
    </div>

    <!-- Kavita Tabs Bar -->
    <div v-if="!loading && series" class="space-y-5">
      <div class="flex items-center justify-between border-b border-[var(--border)]">
        <div class="flex items-center gap-6 text-[var(--text-sm)]" role="tablist">
          <button
            type="button"
            role="tab"
            :aria-selected="activeTab === 'storyline'"
            class="pb-2.5 border-b-2 transition-colors"
            :class="
              activeTab === 'storyline'
                ? 'border-[var(--primary)] text-[var(--foreground)] font-semibold'
                : 'border-transparent text-[var(--muted-foreground)] hover:text-[var(--foreground)]'
            "
            @click="activeTab = 'storyline'"
          >
            {{ t('series.synopsis') }}
          </button>
          <button
            type="button"
            role="tab"
            :aria-selected="activeTab === 'chapters'"
            class="pb-2.5 border-b-2 transition-colors inline-flex items-center gap-1.5"
            :class="
              activeTab === 'chapters'
                ? 'border-[var(--primary)] text-[var(--foreground)] font-semibold'
                : 'border-transparent text-[var(--muted-foreground)] hover:text-[var(--foreground)]'
            "
            @click="activeTab = 'chapters'"
          >
            <span>{{ t('series.chapterUnit') }}</span>
            <span class="px-1.5 py-0.5 rounded-full bg-[var(--bg-subtle)] text-[var(--text-2xs)] tabular-nums">
              {{ chapters.length }}
            </span>
          </button>
        </div>

        <div
          v-if="activeTab === 'chapters'"
          class="inline-flex h-7 mb-1.5 rounded-[var(--radius-sm)] border border-[var(--border)] bg-[var(--card)] overflow-hidden text-[var(--text-xs)]"
          role="group"
          :aria-label="t('series.chapterView')"
        >
          <button
            type="button"
            class="w-7 inline-flex items-center justify-center transition-colors"
            :class="detailViewMode === 'grid' ? 'bg-[var(--primary)] text-[var(--primary-foreground)]' : 'text-[var(--muted-foreground)] hover:text-[var(--foreground)]'"
            :title="t('common.gridView')"
            :aria-label="t('common.gridView')"
            @click="setDetailViewMode('grid')"
          >
            <AppIcon name="grid" :size="14" />
          </button>
          <button
            type="button"
            class="w-7 inline-flex items-center justify-center border-l border-[var(--border)] transition-colors"
            :class="detailViewMode === 'list' ? 'bg-[var(--primary)] text-[var(--primary-foreground)]' : 'text-[var(--muted-foreground)] hover:text-[var(--foreground)]'"
            :title="t('common.listView')"
            :aria-label="t('common.listView')"
            @click="setDetailViewMode('list')"
          >
            <AppIcon name="list" :size="14" />
          </button>
        </div>
      </div>

      <!-- Tab 1: Storyline (Summary + Clean Kavita Portrait Chapter Grid) -->
      <div v-if="activeTab === 'storyline'" class="space-y-5">
        <p
          v-if="series.summary"
          class="text-[var(--text-xs)] leading-[var(--leading-relaxed)] text-[var(--muted-foreground)] max-w-3xl"
        >
          {{ series.summary }}
        </p>

        <div class="grid grid-cols-2 sm:grid-cols-4 md:grid-cols-5 lg:grid-cols-6 xl:grid-cols-7 gap-3.5">
          <article
            v-for="chapter in chapters"
            :key="chapter.id"
            tabindex="0"
            role="button"
            class="group flex flex-col rounded-[var(--radius-md)] overflow-hidden bg-[var(--card)] border border-[var(--border)] hover:border-[var(--primary)] transition-colors cursor-pointer"
            @click="openChapter(chapter)"
            @keydown.enter.self="openChapter(chapter)"
            @keydown.space.self.prevent="openChapter(chapter)"
          >
            <div class="relative cover-ratio w-full overflow-hidden bg-[var(--bg-subtle)]">
              <img
                v-if="getCoverImageUrl(chapter.coverPath || series.coverPath, chapter.updatedAt)"
                :src="getCoverImageUrl(chapter.coverPath || series.coverPath, chapter.updatedAt)!"
                :alt="chapter.title"
                loading="lazy"
                class="w-full h-full object-cover transition-transform duration-200 group-hover:scale-[1.03]"
              />
              <!-- Unread Corner Triangle (Kavita Style) -->
              <div
                v-if="isChapterUnread(chapter)"
                class="absolute top-0 right-0 w-0 h-0 border-t-[18px] border-l-[18px] border-t-[var(--primary)] border-l-transparent"
                :title="t('series.unread')"
              />
              <!-- Cloud / Hard-Drive Status (Top-Left) -->
              <div class="absolute top-1.5 left-1.5 flex items-center gap-1">
                <span
                  class="w-2.5 h-2.5 rounded-full ring-2 ring-black/40"
                  :style="{ backgroundColor: chapter.storageType === 'GDRIVE_ENC' ? '#22c55e' : '#ef4444' }"
                  :title="chapter.storageType === 'GDRIVE_ENC' ? t('series.syncedToGoogleDrive') : t('common.localOnly')"
                />
                <button
                  v-if="authStore.isAdmin"
                  type="button"
                  :disabled="pinningChapterId === chapter.id"
                  :title="getHardIconTitle(chapter)"
                  :aria-label="getHardIconTitle(chapter)"
                  class="w-6 h-6 rounded-[var(--radius-sm)] bg-black/65 hover:bg-black/85 border border-white/15 flex items-center justify-center transition-colors disabled:opacity-50"
                  @click.stop="toggleChapterPin(chapter)"
                >
                  <svg
                    xmlns="http://www.w3.org/2000/svg"
                    viewBox="0 0 24 24"
                    fill="currentColor"
                    class="w-3.5 h-3.5"
                    :class="pinningChapterId === chapter.id ? 'animate-pulse' : ''"
                    :style="{
                      color: chapter.isPinned
                        ? '#22c55e'
                        : chapter.isCached
                          ? '#eab308'
                          : '#9ca3af',
                    }"
                  >
                    <path d="M2 14h20v4a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2v-4zm2.22-8.7A2 2 0 0 1 6.06 4h11.88a2 2 0 0 1 1.84 1.3L22 12H2l2.22-6.7zM16 17a1 1 0 1 0 0-2 1 1 0 0 0 0 2zm3 0a1 1 0 1 0 0-2 1 1 0 0 0 0 2z" />
                  </svg>
                </button>
              </div>
              <!-- Progress Bar -->
              <div class="absolute inset-x-0 bottom-0 h-1 bg-black/55">
                <div
                  class="h-full bg-[var(--primary)] transition-[width] duration-200"
                  :style="{ width: `${getChapterProgressPercent(chapter)}%` }"
                />
              </div>
            </div>

            <div class="px-2 py-2 space-y-1.5">
              <div
                class="text-[var(--text-xs)] font-medium text-[var(--foreground)] truncate"
                :title="chapter.title"
              >
                {{ chapter.title }}
              </div>
              <ChapterFileActions :chapter-id="chapter.id" :is-admin="authStore.isAdmin"
                @manage="openImport($event, chapter)" />
              <div class="flex items-center justify-between gap-1">
                <button
                  type="button"
                  :disabled="busyChapterId === chapter.id"
                  :title="chapter.progress?.isCompleted ? t('series.markAsUnread') : t('series.markAsRead')"
                  :aria-label="chapter.progress?.isCompleted ? t('series.markAsUnread') : t('series.markAsRead')"
                  class="w-9 h-9 sm:w-6 sm:h-6 rounded-[var(--radius-sm)] border inline-flex items-center justify-center transition-colors disabled:opacity-50"
                  :class="
                    chapter.progress?.isCompleted
                      ? 'border-[var(--success-border)] bg-[var(--success-subtle)] text-[var(--success-foreground)]'
                      : 'border-[var(--border)] bg-[var(--bg-subtle)] text-[var(--muted-foreground)] hover:text-[var(--foreground)]'
                  "
                  @click.stop="toggleChapterRead(chapter)"
                >
                  <AppIcon name="check" :size="13" />
                </button>
                <div class="flex items-center gap-1">
                  <button
                    v-if="canMarkPreviousRead(chapter)"
                    type="button"
                    :disabled="busyChapterId === chapter.id"
                    :title="t('series.markAsReadThroughThisChapter')"
                    :aria-label="t('series.markAsReadThroughThisChapter')"
                    class="w-9 h-9 sm:w-6 sm:h-6 rounded-[var(--radius-sm)] border border-[var(--border)] bg-[var(--bg-subtle)] hover:bg-[var(--card-hover)] text-[var(--muted-foreground)] hover:text-[var(--foreground)] inline-flex items-center justify-center transition-colors disabled:opacity-50"
                    @click.stop="handleMarkPreviousRead(chapter)"
                  >
                    <AppIcon name="check-all" :size="13" />
                  </button>
                  <button
                    type="button"
                    :title="t('series.addToAReadingList')"
                    :aria-label="t('series.addToAReadingList')"
                    class="w-9 h-9 sm:w-6 sm:h-6 rounded-[var(--radius-sm)] border border-[var(--border)] bg-[var(--bg-subtle)] hover:bg-[var(--card-hover)] text-[var(--muted-foreground)] hover:text-[var(--foreground)] inline-flex items-center justify-center transition-colors"
                    @click.stop="openReadingListModal({ type: 'chapter', chapter })"
                  >
                    <AppIcon name="list-plus" :size="13" />
                  </button>
                  <button
                    v-if="authStore.isAdmin"
                    type="button"
                    :title="t('series.deleteChapter')"
                    :aria-label="t('series.deleteChapter')"
                    class="w-9 h-9 sm:w-6 sm:h-6 rounded-[var(--radius-sm)] border border-[var(--danger-border)] text-[var(--danger-foreground)] hover:bg-[var(--danger-subtle)] inline-flex items-center justify-center"
                    @click.stop="handleDeleteChapter(chapter)"
                  >
                    <AppIcon name="trash" :size="13" />
                  </button>
                </div>
              </div>
            </div>
          </article>
        </div>
      </div>

      <!-- Tab 2: Chapters (Volume Groups + Grid/List View) -->
      <div v-else class="space-y-4">
        <div v-for="group in groupedVolumes" :key="group.id" class="space-y-3"
          @drop="dropArchive($event, group.id)">
          <div
            v-if="groupedVolumes.length > 1 || group.id > 0"
            class="w-full flex items-center justify-between gap-2 px-3 py-2 rounded-[var(--radius-md)] bg-[var(--card)] border border-[var(--border)] hover:bg-[var(--card-hover)] transition-colors"
          >
            <button
              type="button"
              class="flex-1 flex items-center gap-2 min-w-0 text-left"
              :aria-expanded="!collapsedVolumeIds.includes(group.id)"
              @click="toggleVolumeCollapse(group.id)"
            >
              <svg
                xmlns="http://www.w3.org/2000/svg"
                viewBox="0 0 20 20"
                fill="currentColor"
                class="w-4 h-4 text-[var(--muted-foreground)] transition-transform duration-150 shrink-0"
                :class="collapsedVolumeIds.includes(group.id) ? '-rotate-90' : ''"
              >
                <path
                  fill-rule="evenodd"
                  d="M5.23 7.21a.75.75 0 011.06.02L10 11.168l3.71-3.938a.75.75 0 111.08 1.04l-4.25 4.5a.75.75 0 01-1.08 0l-4.25-4.5a.75.75 0 01.02-1.06z"
                  clip-rule="evenodd"
                />
              </svg>
              <h2 class="text-[var(--text-sm)] font-semibold truncate">{{ group.name }}</h2>
            </button>
            <button v-if="authStore.isAdmin && group.id > 0" type="button" class="text-sm underline"
              @click="openImport('ADD', undefined, undefined, volumes.find(volume => volume.id === group.id)?.volumeNumber)"
              @drop.prevent.stop="dropArchive($event, group.id)">
              {{ t('imports.add') }}
            </button>
            <div class="flex items-center gap-2 shrink-0">
              <span class="text-[var(--text-2xs)] text-[var(--muted-foreground)] tabular-nums">
                {{ t('series.itemCount', { length: group.chapters.length }, group.chapters.length) }}
              </span>
              <button
                v-if="group.id > 0 && group.chapters.length > 0"
                type="button"
                :disabled="busyVolumeId === group.id"
                :title="isVolumeCompleted(group.chapters) ? t('series.markVolumeAsUnread') : t('series.markVolumeAsRead')"
                :aria-label="isVolumeCompleted(group.chapters) ? t('series.markVolumeAsUnread') : t('series.markVolumeAsRead')"
                class="w-6 h-6 rounded-[var(--radius-sm)] border inline-flex items-center justify-center transition-colors disabled:opacity-50"
                :class="
                  isVolumeCompleted(group.chapters)
                    ? 'border-[var(--success-border)] bg-[var(--success-subtle)] text-[var(--success-foreground)]'
                    : 'border-[var(--border)] bg-[var(--bg-subtle)] text-[var(--muted-foreground)] hover:text-[var(--foreground)]'
                "
                @click.stop="toggleVolumeRead(group.id, group.chapters)"
              >
                <AppIcon name="check-all" :size="13" />
              </button>
            </div>
          </div>

          <template v-if="!collapsedVolumeIds.includes(group.id)">
            <!-- Grid View (Kavita Portrait Cards) -->
            <div v-if="detailViewMode === 'grid'" class="grid grid-cols-2 sm:grid-cols-4 md:grid-cols-5 lg:grid-cols-6 xl:grid-cols-7 gap-3.5">
              <article
                v-for="chapter in group.chapters"
                :key="chapter.id"
                tabindex="0"
                role="button"
                class="group flex flex-col rounded-[var(--radius-md)] overflow-hidden bg-[var(--card)] border border-[var(--border)] hover:border-[var(--primary)] transition-colors cursor-pointer"
                @click="openChapter(chapter)"
                @keydown.enter.self="openChapter(chapter)"
                @keydown.space.self.prevent="openChapter(chapter)"
              >
                <div class="relative cover-ratio w-full overflow-hidden bg-[var(--bg-subtle)]">
                  <img
                    v-if="getCoverImageUrl(chapter.coverPath || series.coverPath, chapter.updatedAt)"
                    :src="getCoverImageUrl(chapter.coverPath || series.coverPath, chapter.updatedAt)!"
                    :alt="chapter.title"
                    loading="lazy"
                    class="w-full h-full object-cover transition-transform duration-200 group-hover:scale-[1.03]"
                  />
                  <div
                    v-if="isChapterUnread(chapter)"
                    class="absolute top-0 right-0 w-0 h-0 border-t-[18px] border-l-[18px] border-t-[var(--primary)] border-l-transparent"
                    :title="t('series.unread')"
                  />
                  <div class="absolute top-1.5 left-1.5 flex items-center gap-1">
                    <span
                      class="w-2.5 h-2.5 rounded-full ring-2 ring-black/40"
                      :style="{ backgroundColor: chapter.storageType === 'GDRIVE_ENC' ? '#22c55e' : '#ef4444' }"
                      :title="chapter.storageType === 'GDRIVE_ENC' ? t('series.syncedToGoogleDrive') : t('common.localOnly')"
                    />
                    <button
                      v-if="authStore.isAdmin"
                      type="button"
                      :disabled="pinningChapterId === chapter.id"
                      :title="getHardIconTitle(chapter)"
                      :aria-label="getHardIconTitle(chapter)"
                      class="w-6 h-6 rounded-[var(--radius-sm)] bg-black/65 hover:bg-black/85 border border-white/15 flex items-center justify-center transition-colors disabled:opacity-50"
                      @click.stop="toggleChapterPin(chapter)"
                    >
                      <svg
                        xmlns="http://www.w3.org/2000/svg"
                        viewBox="0 0 24 24"
                        fill="currentColor"
                        class="w-3.5 h-3.5"
                        :class="pinningChapterId === chapter.id ? 'animate-pulse' : ''"
                        :style="{
                          color: chapter.isPinned
                            ? '#22c55e'
                            : chapter.isCached
                              ? '#eab308'
                              : '#9ca3af',
                        }"
                      >
                        <path d="M2 14h20v4a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2v-4zm2.22-8.7A2 2 0 0 1 6.06 4h11.88a2 2 0 0 1 1.84 1.3L22 12H2l2.22-6.7zM16 17a1 1 0 1 0 0-2 1 1 0 0 0 0 2zm3 0a1 1 0 1 0 0-2 1 1 0 0 0 0 2z" />
                      </svg>
                    </button>
                  </div>
                  <div class="absolute inset-x-0 bottom-0 h-1 bg-black/55">
                    <div
                      class="h-full bg-[var(--primary)] transition-[width] duration-200"
                      :style="{ width: `${getChapterProgressPercent(chapter)}%` }"
                    />
                  </div>
                </div>
                <div class="px-2 py-2 space-y-1.5">
                  <div
                    class="text-[var(--text-xs)] font-medium text-[var(--foreground)] truncate"
                    :title="chapter.title"
                  >
                    {{ chapter.title }}
                  </div>
                  <ChapterFileActions :chapter-id="chapter.id" :is-admin="authStore.isAdmin"
                    @manage="openImport($event, chapter)" />
                  <div class="flex items-center justify-between gap-1">
                    <button
                      type="button"
                      :disabled="busyChapterId === chapter.id"
                      :title="chapter.progress?.isCompleted ? t('series.markAsUnread') : t('series.markAsRead')"
                      :aria-label="chapter.progress?.isCompleted ? t('series.markAsUnread') : t('series.markAsRead')"
                      class="w-9 h-9 sm:w-6 sm:h-6 rounded-[var(--radius-sm)] border inline-flex items-center justify-center transition-colors disabled:opacity-50"
                      :class="
                        chapter.progress?.isCompleted
                          ? 'border-[var(--success-border)] bg-[var(--success-subtle)] text-[var(--success-foreground)]'
                          : 'border-[var(--border)] bg-[var(--bg-subtle)] text-[var(--muted-foreground)] hover:text-[var(--foreground)]'
                      "
                      @click.stop="toggleChapterRead(chapter)"
                    >
                      <AppIcon name="check" :size="13" />
                    </button>
                    <div class="flex items-center gap-1">
                      <button
                        v-if="canMarkPreviousRead(chapter)"
                        type="button"
                        :disabled="busyChapterId === chapter.id"
                        :title="t('series.markAsReadThroughThisChapter')"
                        :aria-label="t('series.markAsReadThroughThisChapter')"
                        class="w-9 h-9 sm:w-6 sm:h-6 rounded-[var(--radius-sm)] border border-[var(--border)] bg-[var(--bg-subtle)] hover:bg-[var(--card-hover)] text-[var(--muted-foreground)] hover:text-[var(--foreground)] inline-flex items-center justify-center transition-colors disabled:opacity-50"
                        @click.stop="handleMarkPreviousRead(chapter)"
                      >
                        <AppIcon name="check-all" :size="13" />
                      </button>
                      <button
                        type="button"
                        :title="t('series.addToAReadingList')"
                        :aria-label="t('series.addToAReadingList')"
                        class="w-9 h-9 sm:w-6 sm:h-6 rounded-[var(--radius-sm)] border border-[var(--border)] bg-[var(--bg-subtle)] hover:bg-[var(--card-hover)] text-[var(--muted-foreground)] hover:text-[var(--foreground)] inline-flex items-center justify-center transition-colors"
                        @click.stop="openReadingListModal({ type: 'chapter', chapter })"
                      >
                        <AppIcon name="list-plus" :size="13" />
                      </button>
                      <button
                        v-if="authStore.isAdmin"
                        type="button"
                        :title="t('series.deleteChapter')"
                        :aria-label="t('series.deleteChapter')"
                        class="w-9 h-9 sm:w-6 sm:h-6 rounded-[var(--radius-sm)] border border-[var(--danger-border)] text-[var(--danger-foreground)] hover:bg-[var(--danger-subtle)] inline-flex items-center justify-center"
                        @click.stop="handleDeleteChapter(chapter)"
                      >
                        <AppIcon name="trash" :size="13" />
                      </button>
                    </div>
                  </div>
                </div>
              </article>
            </div>

            <!-- Compact List (Table) View -->
            <div
              v-else
              tabindex="0"
              role="region"
              :aria-label="t('series.chapterListFor', { name: group.name })"
              class="overflow-x-auto rounded-[var(--radius-lg)] border border-[var(--border)] bg-[var(--card)] focus:outline-none focus-visible:ring-2 focus-visible:ring-[var(--focus-ring)]"
            >
              <table class="w-full text-left border-collapse text-[var(--text-xs)]">
                <thead class="bg-[var(--sidebar)] border-b border-[var(--border)] text-[var(--muted-foreground)]">
                  <tr>
                    <th class="w-12 px-3 py-2">{{ t('common.cover') }}</th>
                    <th class="px-3 py-2">{{ t('common.title') }}</th>
                    <th class="px-3 py-2 whitespace-nowrap text-right">{{ t('common.size') }}</th>
                    <th class="px-3 py-2 whitespace-nowrap w-40">{{ t('common.progress') }}</th>
                    <th class="px-3 py-2 whitespace-nowrap text-center">{{ t('common.status') }}</th>
                  </tr>
                </thead>
                <tbody class="divide-y divide-[var(--card-border)]">
                  <tr
                    v-for="chapter in group.chapters"
                    :key="chapter.id"
                    tabindex="0"
                    class="hover:bg-[var(--card-hover)] cursor-pointer transition-colors"
                    @click="openChapter(chapter)"
                    @keydown.enter.self="openChapter(chapter)"
                    @keydown.space.self.prevent="openChapter(chapter)"
                  >
                    <td class="px-3 py-2">
                      <div class="w-8 h-12 rounded-[var(--radius-sm)] overflow-hidden bg-[var(--bg-subtle)] border border-[var(--card-border)]">
                        <img
                          v-if="getCoverImageUrl(chapter.coverPath || series.coverPath, chapter.updatedAt)"
                          :src="getCoverImageUrl(chapter.coverPath || series.coverPath, chapter.updatedAt)!"
                          :alt="chapter.title"
                          loading="lazy"
                          class="w-full h-full object-cover"
                        />
                      </div>
                    </td>
                    <td class="px-3 py-2 min-w-[200px]">
                      <div class="font-semibold text-[var(--foreground)] line-clamp-1">{{ chapter.title }}</div>
                      <ChapterFileActions :chapter-id="chapter.id" :is-admin="authStore.isAdmin"
                        @manage="openImport($event, chapter)" />
                    </td>
                    <td class="px-3 py-2 whitespace-nowrap text-right tabular-nums text-[var(--muted-foreground)]">
                      {{ formatFileSize(chapter.fileSize) }}
                    </td>
                    <td class="px-3 py-2 whitespace-nowrap">
                      <div class="flex items-center justify-between gap-2 text-[var(--text-2xs)] text-[var(--muted-foreground)] mb-1">
                        <span class="tabular-nums">{{ chapter.progress?.currentPage ?? 0 }}/{{ chapter.totalPages }}p</span>
                        <span class="tabular-nums">{{ getChapterProgressPercent(chapter) }}%</span>
                      </div>
                      <div class="h-1.5 w-full rounded-[var(--radius-full)] bg-[var(--bg-subtle)] overflow-hidden">
                        <div
                          class="h-full bg-[var(--primary)]"
                          :style="{ width: `${getChapterProgressPercent(chapter)}%` }"
                        />
                      </div>
                    </td>
                    <td class="px-3 py-2 whitespace-nowrap text-center">
                      <div class="inline-flex items-center gap-1.5">
                        <span
                          class="w-2.5 h-2.5 rounded-full inline-block"
                          :style="{ backgroundColor: chapter.storageType === 'GDRIVE_ENC' ? '#22c55e' : '#ef4444' }"
                          :title="chapter.storageType === 'GDRIVE_ENC' ? t('series.syncedToGoogleDrive') : t('common.localOnly')"
                        />
                        <button
                          v-if="authStore.isAdmin"
                          type="button"
                          :disabled="pinningChapterId === chapter.id"
                          :title="getHardIconTitle(chapter)"
                          :aria-label="getHardIconTitle(chapter)"
                          class="w-9 h-9 sm:w-6 sm:h-6 rounded-[var(--radius-sm)] bg-[var(--bg-subtle)] hover:bg-[var(--card-hover)] border border-[var(--border)] inline-flex items-center justify-center transition-colors disabled:opacity-50"
                          @click.stop="toggleChapterPin(chapter)"
                        >
                          <svg
                            xmlns="http://www.w3.org/2000/svg"
                            viewBox="0 0 24 24"
                            fill="currentColor"
                            class="w-3.5 h-3.5"
                            :class="pinningChapterId === chapter.id ? 'animate-pulse' : ''"
                            :style="{
                              color: chapter.isPinned
                                ? '#22c55e'
                                : chapter.isCached
                                  ? '#eab308'
                                  : '#9ca3af',
                            }"
                          >
                            <path d="M2 14h20v4a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2v-4zm2.22-8.7A2 2 0 0 1 6.06 4h11.88a2 2 0 0 1 1.84 1.3L22 12H2l2.22-6.7zM16 17a1 1 0 1 0 0-2 1 1 0 0 0 0 2zm3 0a1 1 0 1 0 0-2 1 1 0 0 0 0 2z" />
                          </svg>
                        </button>
                        <button
                          type="button"
                          :disabled="busyChapterId === chapter.id"
                          :title="chapter.progress?.isCompleted ? t('series.markAsUnread') : t('series.markAsRead')"
                          :aria-label="chapter.progress?.isCompleted ? t('series.markAsUnread') : t('series.markAsRead')"
                          class="w-9 h-9 sm:w-6 sm:h-6 rounded-[var(--radius-sm)] border inline-flex items-center justify-center transition-colors disabled:opacity-50"
                          :class="
                            chapter.progress?.isCompleted
                              ? 'border-[var(--success-border)] bg-[var(--success-subtle)] text-[var(--success-foreground)]'
                              : 'border-[var(--border)] bg-[var(--bg-subtle)] text-[var(--muted-foreground)] hover:text-[var(--foreground)]'
                          "
                          @click.stop="toggleChapterRead(chapter)"
                        >
                          <AppIcon name="check" :size="13" />
                        </button>
                        <button
                          v-if="canMarkPreviousRead(chapter)"
                          type="button"
                          :disabled="busyChapterId === chapter.id"
                          :title="t('series.markAsReadThroughThisChapter')"
                          :aria-label="t('series.markAsReadThroughThisChapter')"
                          class="w-9 h-9 sm:w-6 sm:h-6 rounded-[var(--radius-sm)] border border-[var(--border)] bg-[var(--bg-subtle)] hover:bg-[var(--card-hover)] text-[var(--muted-foreground)] hover:text-[var(--foreground)] inline-flex items-center justify-center transition-colors disabled:opacity-50"
                          @click.stop="handleMarkPreviousRead(chapter)"
                        >
                          <AppIcon name="check-all" :size="13" />
                        </button>
                        <button
                          type="button"
                          :title="t('series.addToAReadingList')"
                          :aria-label="t('series.addToAReadingList')"
                          class="w-9 h-9 sm:w-6 sm:h-6 rounded-[var(--radius-sm)] border border-[var(--border)] bg-[var(--bg-subtle)] hover:bg-[var(--card-hover)] text-[var(--muted-foreground)] hover:text-[var(--foreground)] inline-flex items-center justify-center transition-colors"
                          @click.stop="openReadingListModal({ type: 'chapter', chapter })"
                        >
                          <AppIcon name="list-plus" :size="13" />
                        </button>
                        <button
                          v-if="authStore.isAdmin"
                          type="button"
                          :title="t('series.deleteChapter')"
                          :aria-label="t('series.deleteChapter')"
                          class="w-9 h-9 sm:w-6 sm:h-6 rounded-[var(--radius-sm)] border border-[var(--danger-border)] text-[var(--danger-foreground)] hover:bg-[var(--danger-subtle)] inline-flex items-center justify-center"
                          @click.stop="handleDeleteChapter(chapter)"
                        >
                          <AppIcon name="trash" :size="13" />
                        </button>
                      </div>
                    </td>
                  </tr>
                </tbody>
              </table>
            </div>
          </template>
        </div>
      </div>
    </div>

    <ChapterImportDialog v-if="series && importDialog" :series-id="series.id" :title="series.title"
      :volumes="volumes" :chapters="chapters" :action="importDialog.action" :chapter="importDialog.chapter"
      :initial-files="importDialog.files" :initial-volume="importDialog.volume"
      @registered="loadDetail(true)" @close="importDialog = undefined" />

    <!-- Series Default Reader Settings Modal -->
    <SeriesSettingsModal
      v-if="series"
      :open="settingsModalOpen"
      :series-title="series.title"
      :model-value="seriesSettings"
      :saving="savingSettings"
      @close="settingsModalOpen = false"
      @save="handleSaveSeriesSettings"
      @reset="handleResetSeriesSettings"
    />

    <!-- Series Metadata Edit Modal -->
    <SeriesMetadataModal
      v-if="series"
      :open="showEditModal"
      :series="series"
      :saving="savingMetadata"
      :uploading-cover="uploadingCover"
      :cover-error="coverUploadError"
      @close="showEditModal = false"
      @save="handleSaveMetadata"
      @upload-cover="handleUploadSeriesCover"
    />

    <!-- Collection Modal -->
    <SeriesCollectionModal
      v-if="series"
      :open="showCollectionModal"
      :series-id="series.id"
      :collections="collections"
      @close="showCollectionModal = false"
      @toggle="toggleCollectionMembership"
      @create="handleCreateAndAddCollection"
    />

    <!-- Reading List Modal -->
    <SeriesReadingListModal
      v-if="series"
      :open="readingListTarget !== null"
      :target-label="readingListTargetLabel"
      :reading-lists="readingLists"
      :loading="loadingReadingLists"
      :saving="savingReadingList"
      @close="readingListTarget = null"
      @select="handleAddToReadingList"
      @create="handleCreateAndAddReadingList"
    />

    <!-- Delete Confirmation Modal (with optional remote Drive file deletion) -->
    <ConfirmModal
      v-if="series"
      :open="deleteTarget !== null"
      :title="deleteModalTitle"
      :confirm-label="t('common.delete')"
      :danger="true"
      :loading="deletingItem"
      @confirm="confirmDelete"
      @cancel="!deletingItem && (deleteTarget = null)"
    >
      <label class="flex items-start gap-2 cursor-pointer p-2.5 rounded-[var(--radius-sm)] border border-[var(--border)] bg-[var(--background)]">
        <input
          v-model="deleteRemoteFiles"
          type="checkbox"
          class="mt-0.5 accent-[var(--danger)]"
        />
        <span>
          <span class="block font-medium text-[var(--foreground)]">{{ t('series.alsoDeleteTheEncryptedBackupOnGoogleDrive') }}</span>
          <span class="block text-[var(--text-2xs)] text-[var(--muted-foreground)]">
            {{ t('series.clearThisOptionToKeepTheBackupOn') }}
          </span>
        </span>
      </label>
    </ConfirmModal>
  </section>
</template>
