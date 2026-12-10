<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import SeriesSettingsModal from '@/components/SeriesSettingsModal.vue'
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
  type CollectionItem,
  type ReadingListSummary,
} from '@/api/library'
import { deleteReaderSettings, saveReaderSettings } from '@/api/reader'
import { useChapterDownloadPolling } from '@/composables/useChapterDownloadPolling'
import { useAuthStore } from '@/stores/auth'
import type { AgeRating, Chapter, PublicationStatus, ResolvedReaderSettings, Series, Volume } from '@/types/models'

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
const newCollectionName = ref('')
const readingLists = ref<ReadingListSummary[]>([])
const readingListTarget = ref<{ type: 'series' } | { type: 'chapter'; chapter: Chapter } | null>(null)
const newReadingListName = ref('')
const loadingReadingLists = ref(false)
const savingReadingList = ref(false)
const batchReadBusy = ref(false)
const busyChapterId = ref<number | null>(null)
const busyVolumeId = ref<number | null>(null)
const showEditModal = ref(false)
const savingMetadata = ref(false)
const deleteTarget = ref<{ type: 'series' } | { type: 'chapter'; chapter: Chapter } | null>(null)
const deleteRemoteFiles = ref(false)
const deletingItem = ref(false)
const editForm = reactive<{
  title: string
  titleLocked: boolean
  coverLocked: boolean
  sortTitle: string
  localizedTitle: string
  author: string
  artist: string
  publisher: string
  publicationStatus: PublicationStatus
  ageRating: AgeRating
  tagsText: string
  summary: string
}>({
  title: '',
  titleLocked: false,
  coverLocked: false,
  sortTitle: '',
  localizedTitle: '',
  author: '',
  artist: '',
  publisher: '',
  publicationStatus: 'ONGOING',
  ageRating: 'EVERYONE',
  tagsText: '',
  summary: '',
})

const seriesId = computed(() => Number(route.params.id))

const settingsSummary = computed(() => {
  const dir = seriesSettings.value.readDirection ?? 'RTL'
  if (dir === 'TB') {
    return `TB · 좌우 여백 ${seriesSettings.value.webtoonSideMargin ?? 0}%`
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
    return [{ id: 0, name: '전체 권 / 화', chapters: chapters.value }]
  }
  return volumes.value.map((vol) => ({
    id: vol.id,
    name: vol.name || `${vol.volumeNumber}권`,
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
  if (pages <= 0) return '1분 미만'
  const totalMinutes = Math.max(1, Math.round(pages / 3))
  if (totalMinutes < 60) return `${totalMinutes}분`
  const hours = Math.round(totalMinutes / 60)
  return `${hours}시간`
})

function formatPublicationStatus(status?: PublicationStatus): string {
  if (status === 'ONGOING') return '연재중'
  if (status === 'COMPLETED') return '완결'
  if (status === 'HIATUS') return '휴재'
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
      ? `시리즈 전체(${res.updatedCount}개 화)를 안 읽음 처리했습니다.`
      : `시리즈 전체(${res.updatedCount}개 화)를 읽음 처리했습니다.`
  } catch {
    errorMessage.value = '시리즈 읽음 상태 변경에 실패했습니다.'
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
      ? `선택한 볼륨(${res.updatedCount}개 화)을 안 읽음 처리했습니다.`
      : `선택한 볼륨(${res.updatedCount}개 화)을 읽음 처리했습니다.`
  } catch {
    errorMessage.value = '볼륨 읽음 상태 변경에 실패했습니다.'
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
      ? `"${chapter.title}"을(를) 안 읽음 처리했습니다.`
      : `"${chapter.title}"을(를) 읽음 처리했습니다.`
  } catch {
    errorMessage.value = '챕터 읽음 상태 변경에 실패했습니다.'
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
    noticeMessage.value = `"${chapter.title}"까지 총 ${res.updatedCount}개 화를 읽음 처리했습니다.`
  } catch {
    errorMessage.value = '이전 화 일괄 읽음 처리에 실패했습니다.'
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
  if (pinningChapterId.value === chapter.id) return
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
      ? `"${chapter.title}" 파일을 로컬 하드에 영구 보관하도록 설정했습니다.`
      : `"${chapter.title}" 영구 보관을 해제했습니다. (일반 캐시 정책 적용)`
  } catch {
    errorMessage.value = '로컬 보관 상태 변경에 실패했습니다.'
  } finally {
    pinDownloadPolling.stop()
    pinDownloadPolling.reset()
    pinningChapterId.value = null
  }
}

function getHardIconTitle(chapter: Chapter): string {
  if (chapter.isPinned) return '로컬 영구 보관 중 (클릭하여 해제)'
  if (chapter.isCached) return '임시 캐시됨 (클릭하여 하드에 영구 보관)'
  return '클라우드 전용 (클릭하여 하드에 영구 다운로드)'
}

async function loadDetail(silent = false): Promise<void> {
  if (!Number.isFinite(seriesId.value)) return
  if (!silent) {
    loading.value = true
  }
  errorMessage.value = null
  try {
    const [data, wantStatus] = await Promise.all([
      getSeriesDetail(seriesId.value),
      getWantToReadStatus(seriesId.value).catch(() => false),
    ])
    series.value = data.series
    volumes.value = data.volumes
    chapters.value = data.chapters
    seriesSettings.value = data.settings ?? {}
    isWantToRead.value = wantStatus
  } catch {
    errorMessage.value = '시리즈 상세 정보를 불러오지 못했습니다.'
  } finally {
    if (!silent) {
      loading.value = false
    }
  }
}

function openEditModal(): void {
  if (!series.value) return
  editForm.title = series.value.title
  editForm.titleLocked = series.value.titleLocked
  editForm.coverLocked = series.value.coverLocked
  editForm.sortTitle = series.value.sortTitle || ''
  editForm.localizedTitle = series.value.localizedTitle || ''
  editForm.author = series.value.author || ''
  editForm.artist = series.value.artist || ''
  editForm.publisher = series.value.publisher || ''
  editForm.publicationStatus = series.value.publicationStatus
  editForm.ageRating = series.value.ageRating
  editForm.tagsText = (series.value.tags ?? []).join(', ')
  editForm.summary = series.value.summary || ''
  showEditModal.value = true
}

async function handleSaveMetadata(): Promise<void> {
  if (!series.value || !editForm.title.trim()) return
  savingMetadata.value = true
  errorMessage.value = null
  try {
    const tags = editForm.tagsText
      .split(',')
      .map((t) => t.trim())
      .filter(Boolean)
    const updated = await updateSeries(series.value.id, {
      title: editForm.title.trim(),
      titleLocked: editForm.titleLocked,
      coverLocked: editForm.coverLocked,
      sortTitle: editForm.sortTitle.trim() || null,
      localizedTitle: editForm.localizedTitle.trim() || null,
      author: editForm.author.trim() || null,
      artist: editForm.artist.trim() || null,
      publisher: editForm.publisher.trim() || null,
      publicationStatus: editForm.publicationStatus,
      ageRating: editForm.ageRating,
      tags,
      summary: editForm.summary.trim() || null,
    })
    series.value = { ...series.value, ...updated }
    showEditModal.value = false
    noticeMessage.value = '작품 메타데이터가 수정되었습니다.'
  } catch {
    errorMessage.value = '작품 메타데이터 수정에 실패했습니다.'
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
      noticeMessage.value = `"${targetChapter.title}" 챕터가 삭제되었습니다.`
    }
  } catch {
    errorMessage.value = '삭제에 실패했습니다.'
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
    errorMessage.value = '읽고 싶어요 상태 변경에 실패했습니다.'
  }
}

async function openCollectionModal(): Promise<void> {
  try {
    collections.value = await getCollections()
    showCollectionModal.value = true
  } catch {
    errorMessage.value = '컬렉션 목록을 불러오지 못했습니다.'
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
    errorMessage.value = '컬렉션 업데이트에 실패했습니다.'
  }
}

async function handleCreateAndAddCollection(): Promise<void> {
  const name = newCollectionName.value.trim()
  if (!name || !series.value) return
  try {
    const created = await createCollection(name)
    const updated = await addSeriesToCollection(created.id, series.value.id)
    collections.value = [...collections.value, updated]
    newCollectionName.value = ''
  } catch {
    errorMessage.value = '컬렉션 생성에 실패했습니다.'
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
    newReadingListName.value = ''
    readingListTarget.value = target
  } catch {
    errorMessage.value = '리딩 리스트 목록을 불러오지 못했습니다.'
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
        ? `"${series.value.title}" 전체 화를 "${list.name}" 리딩 리스트에 추가했습니다.`
        : `"${target.chapter.title}"을(를) "${list.name}" 리딩 리스트에 추가했습니다.`
  } catch {
    errorMessage.value = '리딩 리스트에 추가하지 못했습니다.'
  } finally {
    savingReadingList.value = false
  }
}

async function handleCreateAndAddReadingList(): Promise<void> {
  const name = newReadingListName.value.trim()
  if (!name || !series.value || !readingListTarget.value || savingReadingList.value) return
  savingReadingList.value = true
  errorMessage.value = null
  try {
    const target = readingListTarget.value
    const created = await createReadingList({ name })
    const payload =
      target.type === 'series'
        ? { seriesId: series.value.id }
        : { chapterIds: [target.chapter.id] }
    const detail = await addReadingListItems(created.id, payload)
    readingLists.value = [{ ...created, itemCount: detail.itemCount }, ...readingLists.value]
    newReadingListName.value = ''
    readingListTarget.value = null
    noticeMessage.value = `"${created.name}" 리딩 리스트를 생성하고 항목을 추가했습니다.`
  } catch {
    errorMessage.value = '리딩 리스트 생성에 실패했습니다.'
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
      webtoonSideMargin: payload.webtoonSideMargin,
      pageEffect: payload.pageEffect ?? null,
    })
    seriesSettings.value = { ...seriesSettings.value, ...payload }
    settingsModalOpen.value = false
    noticeMessage.value = '시리즈 기본 보기 설정이 저장되었습니다.'
  } catch {
    errorMessage.value = '시리즈 보기 설정 저장에 실패했습니다.'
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
    noticeMessage.value = '시리즈 보기 설정을 상위 라이브러리 기본값으로 초기화했습니다.'
  } catch {
    errorMessage.value = '보기 설정 초기화에 실패했습니다.'
  } finally {
    savingSettings.value = false
  }
}

watch(seriesId, () => {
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
</script>

<template>
  <section class="relative space-y-6">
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
        ← 서재로 돌아가기
      </RouterLink>
    </div>

    <div
      v-if="pinningChapterId !== null && pinDownloadPolling.status.value && pinDownloadPolling.status.value.status === 'DOWNLOADING'"
      class="p-3 rounded-[var(--radius-md)] border border-[var(--border)] bg-[var(--card)] space-y-1.5 text-[var(--text-xs)]"
    >
      <div class="flex items-center justify-between gap-2">
        <span class="font-medium">Google Drive에서 하드로 다운로드 중...</span>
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
        title="닫기"
        aria-label="닫기"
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
      <div class="w-44 md:w-[200px] mx-auto md:mx-0 cover-ratio rounded-[var(--radius-md)] overflow-hidden bg-[var(--bg-subtle)] border border-white/10 shadow-lg shrink-0">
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
              {{ series.totalPages }} 페이지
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
            <span>{{ resumeChapter.progress && resumeChapter.progress.currentPage > 1 ? '이어읽기' : '읽기' }}</span>
          </button>

          <button
            type="button"
            class="h-9 px-3 rounded-[var(--radius-sm)] border border-[var(--border)] bg-[var(--card)]/80 hover:bg-[var(--card-hover)] font-medium inline-flex items-center gap-1.5 transition-colors"
            title="시리즈 기본 보기 설정"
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
            :class="isWantToRead ? 'text-[#eab308] border-[#eab308]/50' : 'text-[var(--muted-foreground)] hover:text-[var(--foreground)]'"
            title="읽고 싶어요"
            aria-label="읽고 싶어요"
            @click="toggleWantToRead"
          >
            <AppIcon :name="isWantToRead ? 'star-filled' : 'star'" :size="16" />
          </button>

          <button
            type="button"
            class="w-9 h-9 rounded-[var(--radius-sm)] border border-[var(--border)] bg-[var(--card)]/80 hover:bg-[var(--card-hover)] text-[var(--muted-foreground)] hover:text-[var(--foreground)] inline-flex items-center justify-center transition-colors"
            title="컬렉션에 추가"
            aria-label="컬렉션에 추가"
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
            :title="allSeriesChaptersCompleted ? '시리즈 전체 안 읽음 처리' : '시리즈 전체 읽음 처리'"
            :aria-label="allSeriesChaptersCompleted ? '시리즈 전체 안 읽음 처리' : '시리즈 전체 읽음 처리'"
            @click="toggleSeriesRead"
          >
            <AppIcon name="check-all" :size="16" />
          </button>

          <button
            type="button"
            class="w-9 h-9 rounded-[var(--radius-sm)] border border-[var(--border)] bg-[var(--card)]/80 hover:bg-[var(--card-hover)] text-[var(--muted-foreground)] hover:text-[var(--foreground)] inline-flex items-center justify-center transition-colors"
            title="리딩 리스트에 추가"
            aria-label="리딩 리스트에 추가"
            @click="openReadingListModal({ type: 'series' })"
          >
            <AppIcon name="list-plus" :size="16" />
          </button>

          <template v-if="authStore.isAdmin">
            <button
              type="button"
              class="w-9 h-9 rounded-[var(--radius-sm)] border border-[var(--border)] bg-[var(--card)]/80 hover:bg-[var(--card-hover)] text-[var(--muted-foreground)] hover:text-[var(--foreground)] inline-flex items-center justify-center transition-colors"
              title="메타데이터 편집"
              aria-label="메타데이터 편집"
              @click="openEditModal"
            >
              <AppIcon name="edit" :size="15" />
            </button>
            <button
              type="button"
              class="w-9 h-9 rounded-[var(--radius-sm)] border border-[var(--danger-border)] bg-[var(--card)]/80 hover:bg-[var(--danger-subtle)] text-[var(--danger-foreground)] inline-flex items-center justify-center transition-colors"
              title="작품 삭제"
              aria-label="작품 삭제"
              @click="handleDeleteSeries"
            >
              <AppIcon name="trash" :size="15" />
            </button>
          </template>
        </div>

        <!-- 2-Column Metadata Grid (Kavita Style) -->
        <div class="grid grid-cols-2 gap-x-8 gap-y-2.5 max-w-xl pt-1 text-[var(--text-xs)]">
          <div>
            <div class="text-[var(--muted-foreground)] font-medium">작가</div>
            <div class="mt-0.5 text-[var(--foreground)]">{{ series.author || '-' }}</div>
          </div>
          <div>
            <div class="text-[var(--muted-foreground)] font-medium">연재 상태</div>
            <div class="mt-0.5 text-[var(--foreground)]">{{ formatPublicationStatus(series.publicationStatus) }}</div>
          </div>
          <div>
            <div class="text-[var(--muted-foreground)] font-medium">출판사</div>
            <div class="mt-0.5 text-[var(--foreground)]">{{ series.publisher || '-' }}</div>
          </div>
          <div>
            <div class="text-[var(--muted-foreground)] font-medium">태그</div>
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
            <span>전체 읽기 진행률</span>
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
            줄거리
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
            <span>화</span>
            <span class="px-1.5 py-0.5 rounded-full bg-[var(--bg-subtle)] text-[var(--text-2xs)] tabular-nums">
              {{ chapters.length }}
            </span>
          </button>
        </div>

        <div
          v-if="activeTab === 'chapters'"
          class="inline-flex h-7 mb-1.5 rounded-[var(--radius-sm)] border border-[var(--border)] bg-[var(--card)] overflow-hidden text-[var(--text-xs)]"
          role="group"
          aria-label="챕터 보기 방식"
        >
          <button
            type="button"
            class="w-7 inline-flex items-center justify-center transition-colors"
            :class="detailViewMode === 'grid' ? 'bg-[var(--primary)] text-[var(--primary-foreground)]' : 'text-[var(--muted-foreground)] hover:text-[var(--foreground)]'"
            title="그리드 보기"
            aria-label="그리드 보기"
            @click="setDetailViewMode('grid')"
          >
            <AppIcon name="grid" :size="14" />
          </button>
          <button
            type="button"
            class="w-7 inline-flex items-center justify-center border-l border-[var(--border)] transition-colors"
            :class="detailViewMode === 'list' ? 'bg-[var(--primary)] text-[var(--primary-foreground)]' : 'text-[var(--muted-foreground)] hover:text-[var(--foreground)]'"
            title="리스트 보기"
            aria-label="리스트 보기"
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
            class="group flex flex-col rounded-[var(--radius-md)] overflow-hidden bg-[var(--card)] border border-[var(--border)] hover:border-[var(--primary)] transition-colors cursor-pointer"
            @click="openChapter(chapter)"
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
                title="읽지 않음"
              />
              <!-- Cloud / Hard-Drive Status (Top-Left) -->
              <div class="absolute top-1.5 left-1.5 flex items-center gap-1">
                <span
                  class="w-2.5 h-2.5 rounded-full ring-2 ring-black/40"
                  :style="{ backgroundColor: chapter.storageType === 'GDRIVE_ENC' ? '#22c55e' : '#ef4444' }"
                  :title="chapter.storageType === 'GDRIVE_ENC' ? 'Google Drive 동기화됨' : '로컬 전용'"
                />
                <button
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
              <div class="flex items-center justify-between gap-1">
                <button
                  type="button"
                  :disabled="busyChapterId === chapter.id"
                  :title="chapter.progress?.isCompleted ? '안 읽음으로 표시' : '읽음으로 표시'"
                  :aria-label="chapter.progress?.isCompleted ? '안 읽음으로 표시' : '읽음으로 표시'"
                  class="w-6 h-6 rounded-[var(--radius-sm)] border inline-flex items-center justify-center transition-colors disabled:opacity-50"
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
                    title="이 화까지 모두 읽음 처리"
                    aria-label="이 화까지 모두 읽음 처리"
                    class="w-6 h-6 rounded-[var(--radius-sm)] border border-[var(--border)] bg-[var(--bg-subtle)] hover:bg-[var(--card-hover)] text-[var(--muted-foreground)] hover:text-[var(--foreground)] inline-flex items-center justify-center transition-colors disabled:opacity-50"
                    @click.stop="handleMarkPreviousRead(chapter)"
                  >
                    <AppIcon name="check-all" :size="13" />
                  </button>
                  <button
                    type="button"
                    title="리딩 리스트에 추가"
                    aria-label="리딩 리스트에 추가"
                    class="w-6 h-6 rounded-[var(--radius-sm)] border border-[var(--border)] bg-[var(--bg-subtle)] hover:bg-[var(--card-hover)] text-[var(--muted-foreground)] hover:text-[var(--foreground)] inline-flex items-center justify-center transition-colors"
                    @click.stop="openReadingListModal({ type: 'chapter', chapter })"
                  >
                    <AppIcon name="list-plus" :size="13" />
                  </button>
                </div>
              </div>
            </div>
          </article>
        </div>
      </div>

      <!-- Tab 2: Chapters (Volume Groups + Grid/List View) -->
      <div v-else class="space-y-4">
        <div v-for="group in groupedVolumes" :key="group.id" class="space-y-3">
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
            <div class="flex items-center gap-2 shrink-0">
              <span class="text-[var(--text-2xs)] text-[var(--muted-foreground)] tabular-nums">
                {{ group.chapters.length }}개 항목
              </span>
              <button
                v-if="group.id > 0 && group.chapters.length > 0"
                type="button"
                :disabled="busyVolumeId === group.id"
                :title="isVolumeCompleted(group.chapters) ? '볼륨 안 읽음 처리' : '볼륨 읽음 처리'"
                :aria-label="isVolumeCompleted(group.chapters) ? '볼륨 안 읽음 처리' : '볼륨 읽음 처리'"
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
                class="group flex flex-col rounded-[var(--radius-md)] overflow-hidden bg-[var(--card)] border border-[var(--border)] hover:border-[var(--primary)] transition-colors cursor-pointer"
                @click="openChapter(chapter)"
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
                    title="읽지 않음"
                  />
                  <div class="absolute top-1.5 left-1.5 flex items-center gap-1">
                    <span
                      class="w-2.5 h-2.5 rounded-full ring-2 ring-black/40"
                      :style="{ backgroundColor: chapter.storageType === 'GDRIVE_ENC' ? '#22c55e' : '#ef4444' }"
                      :title="chapter.storageType === 'GDRIVE_ENC' ? 'Google Drive 동기화됨' : '로컬 전용'"
                    />
                    <button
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
                  <div class="flex items-center justify-between gap-1">
                    <button
                      type="button"
                      :disabled="busyChapterId === chapter.id"
                      :title="chapter.progress?.isCompleted ? '안 읽음으로 표시' : '읽음으로 표시'"
                      :aria-label="chapter.progress?.isCompleted ? '안 읽음으로 표시' : '읽음으로 표시'"
                      class="w-6 h-6 rounded-[var(--radius-sm)] border inline-flex items-center justify-center transition-colors disabled:opacity-50"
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
                        title="이 화까지 모두 읽음 처리"
                        aria-label="이 화까지 모두 읽음 처리"
                        class="w-6 h-6 rounded-[var(--radius-sm)] border border-[var(--border)] bg-[var(--bg-subtle)] hover:bg-[var(--card-hover)] text-[var(--muted-foreground)] hover:text-[var(--foreground)] inline-flex items-center justify-center transition-colors disabled:opacity-50"
                        @click.stop="handleMarkPreviousRead(chapter)"
                      >
                        <AppIcon name="check-all" :size="13" />
                      </button>
                      <button
                        type="button"
                        title="리딩 리스트에 추가"
                        aria-label="리딩 리스트에 추가"
                        class="w-6 h-6 rounded-[var(--radius-sm)] border border-[var(--border)] bg-[var(--bg-subtle)] hover:bg-[var(--card-hover)] text-[var(--muted-foreground)] hover:text-[var(--foreground)] inline-flex items-center justify-center transition-colors"
                        @click.stop="openReadingListModal({ type: 'chapter', chapter })"
                      >
                        <AppIcon name="list-plus" :size="13" />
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
              :aria-label="`${group.name} 챕터 목록`"
              class="overflow-x-auto rounded-[var(--radius-lg)] border border-[var(--border)] bg-[var(--card)] focus:outline-none focus-visible:ring-2 focus-visible:ring-[var(--focus-ring)]"
            >
              <table class="w-full text-left border-collapse text-[var(--text-xs)]">
                <thead class="bg-[var(--sidebar)] border-b border-[var(--border)] text-[var(--muted-foreground)]">
                  <tr>
                    <th class="w-12 px-3 py-2">표지</th>
                    <th class="px-3 py-2">제목</th>
                    <th class="px-3 py-2 whitespace-nowrap text-right">용량</th>
                    <th class="px-3 py-2 whitespace-nowrap w-40">진행률</th>
                    <th class="px-3 py-2 whitespace-nowrap text-center">상태</th>
                  </tr>
                </thead>
                <tbody class="divide-y divide-[var(--card-border)]">
                  <tr
                    v-for="chapter in group.chapters"
                    :key="chapter.id"
                    class="hover:bg-[var(--card-hover)] cursor-pointer transition-colors"
                    @click="openChapter(chapter)"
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
                          :title="chapter.storageType === 'GDRIVE_ENC' ? 'Google Drive 동기화됨' : '로컬 전용'"
                        />
                        <button
                          type="button"
                          :disabled="pinningChapterId === chapter.id"
                          :title="getHardIconTitle(chapter)"
                          :aria-label="getHardIconTitle(chapter)"
                          class="w-6 h-6 rounded-[var(--radius-sm)] bg-[var(--bg-subtle)] hover:bg-[var(--card-hover)] border border-[var(--border)] inline-flex items-center justify-center transition-colors disabled:opacity-50"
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
                          :title="chapter.progress?.isCompleted ? '안 읽음으로 표시' : '읽음으로 표시'"
                          :aria-label="chapter.progress?.isCompleted ? '안 읽음으로 표시' : '읽음으로 표시'"
                          class="w-6 h-6 rounded-[var(--radius-sm)] border inline-flex items-center justify-center transition-colors disabled:opacity-50"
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
                          title="이 화까지 모두 읽음 처리"
                          aria-label="이 화까지 모두 읽음 처리"
                          class="w-6 h-6 rounded-[var(--radius-sm)] border border-[var(--border)] bg-[var(--bg-subtle)] hover:bg-[var(--card-hover)] text-[var(--muted-foreground)] hover:text-[var(--foreground)] inline-flex items-center justify-center transition-colors disabled:opacity-50"
                          @click.stop="handleMarkPreviousRead(chapter)"
                        >
                          <AppIcon name="check-all" :size="13" />
                        </button>
                        <button
                          type="button"
                          title="리딩 리스트에 추가"
                          aria-label="리딩 리스트에 추가"
                          class="w-6 h-6 rounded-[var(--radius-sm)] border border-[var(--border)] bg-[var(--bg-subtle)] hover:bg-[var(--card-hover)] text-[var(--muted-foreground)] hover:text-[var(--foreground)] inline-flex items-center justify-center transition-colors"
                          @click.stop="openReadingListModal({ type: 'chapter', chapter })"
                        >
                          <AppIcon name="list-plus" :size="13" />
                        </button>
                        <button
                          v-if="authStore.isAdmin"
                          type="button"
                          title="챕터 삭제"
                          aria-label="챕터 삭제"
                          class="w-6 h-6 rounded-[var(--radius-sm)] border border-[var(--danger-border)] text-[var(--danger-foreground)] hover:bg-[var(--danger-subtle)] inline-flex items-center justify-center"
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
    <div
      v-if="showEditModal && series"
      class="fixed inset-0 z-40 flex items-center justify-center bg-black/60 p-4 text-[var(--text-xs)]"
      @click.self="showEditModal = false"
    >
      <div
        role="dialog"
        aria-modal="true"
        aria-label="작품 메타데이터 편집"
        class="w-full max-w-lg max-h-[90vh] overflow-y-auto rounded-[var(--radius-lg)] bg-[var(--card)] border border-[var(--border)] shadow-xl p-5 space-y-4"
      >
        <div class="flex items-center justify-between border-b border-[var(--card-border)] pb-3">
          <h3 class="text-[var(--text-sm)] font-semibold">작품 정보 편집</h3>
          <button type="button" class="text-[var(--muted-foreground)] hover:text-[var(--foreground)]" @click="showEditModal = false">✕</button>
        </div>
        <form class="space-y-3" @submit.prevent="handleSaveMetadata">
          <div class="space-y-1">
            <label for="series-edit-title" class="block text-[var(--muted-foreground)]">제목</label>
            <input
              id="series-edit-title"
              v-model="editForm.title"
              type="text"
              required
              :disabled="series.titleLocked && editForm.titleLocked"
              class="w-full h-8 px-2.5 rounded-[var(--radius-sm)] bg-[var(--background)] border border-[var(--border)] disabled:opacity-60"
            />
          </div>
          <div class="flex flex-wrap gap-4">
            <label class="inline-flex items-center gap-1.5">
              <input v-model="editForm.titleLocked" type="checkbox" />
              제목 잠금
            </label>
            <label class="inline-flex items-center gap-1.5" title="회차 표지를 바꿔도 작품 표지를 유지합니다">
              <input v-model="editForm.coverLocked" type="checkbox" />
              작품 표지 잠금
            </label>
          </div>
          <div class="grid grid-cols-2 gap-3">
            <div class="space-y-1">
              <label class="block text-[var(--muted-foreground)]">작가</label>
              <input v-model="editForm.author" type="text" class="w-full h-8 px-2.5 rounded-[var(--radius-sm)] bg-[var(--background)] border border-[var(--border)]" />
            </div>
            <div class="space-y-1">
              <label class="block text-[var(--muted-foreground)]">출판사</label>
              <input v-model="editForm.publisher" type="text" class="w-full h-8 px-2.5 rounded-[var(--radius-sm)] bg-[var(--background)] border border-[var(--border)]" />
            </div>
          </div>
          <div class="grid grid-cols-2 gap-3">
            <div class="space-y-1">
              <label class="block text-[var(--muted-foreground)]">연재 상태</label>
              <select v-model="editForm.publicationStatus" class="w-full h-8 px-2.5 rounded-[var(--radius-sm)] bg-[var(--background)] border border-[var(--border)]">
                <option value="ONGOING">연재중</option>
                <option value="COMPLETED">완결</option>
                <option value="HIATUS">휴재</option>
              </select>
            </div>
            <div class="space-y-1">
              <label class="block text-[var(--muted-foreground)]">연령 등급</label>
              <select v-model="editForm.ageRating" class="w-full h-8 px-2.5 rounded-[var(--radius-sm)] bg-[var(--background)] border border-[var(--border)]">
                <option value="EVERYONE">EVERYONE</option>
                <option value="TEEN">TEEN (12+)</option>
                <option value="MATURE">MATURE (15+)</option>
                <option value="ADULT">ADULT (19+)</option>
              </select>
            </div>
          </div>
          <div class="space-y-1">
            <label class="block text-[var(--muted-foreground)]">태그 (쉼표로 구분)</label>
            <input
              v-model="editForm.tagsText"
              type="text"
              placeholder="예: 액션, 판타지, 완결추천"
              class="w-full h-8 px-2.5 rounded-[var(--radius-sm)] bg-[var(--background)] border border-[var(--border)]"
            />
          </div>
          <div class="space-y-1">
            <label class="block text-[var(--muted-foreground)]">줄거리</label>
            <textarea v-model="editForm.summary" rows="3" class="w-full p-2.5 rounded-[var(--radius-sm)] bg-[var(--background)] border border-[var(--border)]" />
          </div>
          <div class="flex justify-end gap-2 pt-2 border-t border-[var(--card-border)]">
            <button type="button" class="px-3 py-1.5 rounded-[var(--radius-sm)] border border-[var(--border)]" @click="showEditModal = false">취소</button>
            <button type="submit" :disabled="savingMetadata" class="px-4 py-1.5 rounded-[var(--radius-sm)] bg-[var(--primary)] text-[var(--primary-foreground)] font-semibold">
              {{ savingMetadata ? '저장 중...' : '저장' }}
            </button>
          </div>
        </form>
      </div>
    </div>

    <!-- Collection Modal -->
    <div
      v-if="showCollectionModal && series"
      class="fixed inset-0 z-40 flex items-center justify-center bg-black/60 p-4 text-[var(--text-xs)]"
      @click.self="showCollectionModal = false"
    >
      <div
        role="dialog"
        aria-modal="true"
        aria-label="컬렉션에 추가"
        class="w-full max-w-sm rounded-[var(--radius-lg)] bg-[var(--card)] border border-[var(--border)] shadow-xl p-5 space-y-4"
      >
        <div class="flex items-center justify-between border-b border-[var(--card-border)] pb-3">
          <h3 class="text-[var(--text-sm)] font-semibold">컬렉션 관리</h3>
          <button type="button" class="text-[var(--muted-foreground)] hover:text-[var(--foreground)]" @click="showCollectionModal = false">✕</button>
        </div>
        <div class="space-y-2 max-h-56 overflow-y-auto">
          <label
            v-for="col in collections"
            :key="col.id"
            class="flex items-center justify-between p-2 rounded-[var(--radius-sm)] hover:bg-[var(--card-hover)] cursor-pointer"
          >
            <span class="flex items-center gap-2">
              <input
                type="checkbox"
                :checked="isInCollection(col)"
                class="accent-[var(--primary)]"
                @change="toggleCollectionMembership(col)"
              />
              <span>{{ col.name }}</span>
            </span>
            <span class="text-[var(--text-2xs)] text-[var(--muted-foreground)]">{{ col.seriesCount }}</span>
          </label>
          <p v-if="collections.length === 0" class="text-[var(--muted-foreground)] text-center py-2">
            아직 컬렉션이 없습니다.
          </p>
        </div>
        <form class="flex items-center gap-2 pt-2 border-t border-[var(--card-border)]" @submit.prevent="handleCreateAndAddCollection">
          <input
            v-model="newCollectionName"
            type="text"
            placeholder="새 컬렉션 이름..."
            class="flex-1 h-8 px-2.5 rounded-[var(--radius-sm)] bg-[var(--background)] border border-[var(--border)]"
          />
          <button type="submit" class="h-8 px-3 rounded-[var(--radius-sm)] bg-[var(--primary)] text-[var(--primary-foreground)] font-medium">
            추가
          </button>
        </form>
      </div>
    </div>

    <!-- Reading List Modal -->
    <div
      v-if="readingListTarget && series"
      class="fixed inset-0 z-40 flex items-center justify-center bg-black/60 p-4 text-[var(--text-xs)]"
      @click.self="!savingReadingList && (readingListTarget = null)"
    >
      <div
        role="dialog"
        aria-modal="true"
        aria-label="리딩 리스트에 추가"
        class="w-full max-w-sm rounded-[var(--radius-lg)] bg-[var(--card)] border border-[var(--border)] shadow-xl p-5 space-y-4"
      >
        <div class="flex items-center justify-between border-b border-[var(--card-border)] pb-3">
          <div class="min-w-0">
            <h3 class="text-[var(--text-sm)] font-semibold">리딩 리스트에 추가</h3>
            <p class="text-[var(--text-2xs)] text-[var(--muted-foreground)] truncate mt-0.5">
              {{
                readingListTarget.type === 'series'
                  ? `${series.title} (전체 화)`
                  : readingListTarget.chapter.title
              }}
            </p>
          </div>
          <button
            type="button"
            :disabled="savingReadingList"
            class="text-[var(--muted-foreground)] hover:text-[var(--foreground)] shrink-0"
            @click="readingListTarget = null"
          >
            ✕
          </button>
        </div>
        <div class="space-y-1.5 max-h-56 overflow-y-auto">
          <p v-if="loadingReadingLists" class="text-[var(--muted-foreground)] text-center py-3">
            리딩 리스트를 불러오는 중...
          </p>
          <template v-else>
            <button
              v-for="list in readingLists"
              :key="list.id"
              type="button"
              :disabled="savingReadingList"
              class="w-full flex items-center justify-between gap-2 p-2 rounded-[var(--radius-sm)] border border-transparent hover:border-[var(--border)] hover:bg-[var(--card-hover)] text-left transition-colors disabled:opacity-50"
              @click="handleAddToReadingList(list)"
            >
              <span class="truncate font-medium text-[var(--foreground)]">{{ list.name }}</span>
              <span class="text-[var(--text-2xs)] text-[var(--muted-foreground)] tabular-nums shrink-0">
                {{ list.itemCount }}화
              </span>
            </button>
            <p v-if="readingLists.length === 0" class="text-[var(--muted-foreground)] text-center py-2">
              아직 리딩 리스트가 없습니다.
            </p>
          </template>
        </div>
        <form class="flex items-center gap-2 pt-2 border-t border-[var(--card-border)]" @submit.prevent="handleCreateAndAddReadingList">
          <input
            v-model="newReadingListName"
            type="text"
            placeholder="새 리딩 리스트 이름..."
            class="flex-1 h-8 px-2.5 rounded-[var(--radius-sm)] bg-[var(--background)] border border-[var(--border)]"
          />
          <button
            type="submit"
            :disabled="savingReadingList || !newReadingListName.trim()"
            class="h-8 px-3 rounded-[var(--radius-sm)] bg-[var(--primary)] text-[var(--primary-foreground)] font-medium disabled:opacity-50"
          >
            추가
          </button>
        </form>
      </div>
    </div>

    <!-- Delete Confirmation Modal (with optional remote Drive file deletion) -->
    <div
      v-if="deleteTarget && series"
      class="fixed inset-0 z-40 flex items-center justify-center bg-black/60 p-4 text-[var(--text-xs)]"
      @click.self="!deletingItem && (deleteTarget = null)"
    >
      <div
        role="dialog"
        aria-modal="true"
        aria-label="삭제 확인"
        class="w-full max-w-sm rounded-[var(--radius-lg)] bg-[var(--card)] border border-[var(--border)] shadow-xl p-5 space-y-4"
      >
        <div class="font-semibold text-[var(--text-sm)]">
          {{
            deleteTarget.type === 'series'
              ? `"${series.title}" 작품을 삭제하시겠습니까?`
              : `"${deleteTarget.chapter.title}" 챕터를 삭제하시겠습니까?`
          }}
        </div>

        <label class="flex items-start gap-2 cursor-pointer p-2.5 rounded-[var(--radius-sm)] border border-[var(--border)] bg-[var(--background)]">
          <input
            v-model="deleteRemoteFiles"
            type="checkbox"
            class="mt-0.5 accent-[#dc2626]"
          />
          <span>
            <span class="block font-medium text-[var(--foreground)]">Google Drive에 백업된 암호화 파일도 함께 삭제</span>
            <span class="block text-[var(--text-2xs)] text-[var(--muted-foreground)]">
              체크 해제 시 원격 Drive 백업 파일은 보존됩니다.
            </span>
          </span>
        </label>

        <div class="flex justify-end gap-2">
          <button
            type="button"
            :disabled="deletingItem"
            class="px-3 py-1.5 rounded-[var(--radius-sm)] border border-[var(--border)]"
            @click="deleteTarget = null"
          >
            취소
          </button>
          <button
            type="button"
            :disabled="deletingItem"
            class="px-3 py-1.5 rounded-[var(--radius-sm)] bg-[#dc2626] hover:bg-[#b91c1c] text-white font-semibold disabled:opacity-50"
            @click="confirmDelete"
          >
            {{ deletingItem ? '삭제 중...' : '삭제' }}
          </button>
        </div>
      </div>
    </div>
  </section>
</template>
