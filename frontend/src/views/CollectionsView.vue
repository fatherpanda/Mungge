<script setup lang="ts">
import { isAxiosError } from 'axios'
import { computed, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import SeriesCard from '@/components/SeriesCard.vue'
import AppIcon from '@/components/AppIcon.vue'
import {
  createCollection,
  createReadingList,
  deleteBookmark,
  deleteCollection,
  deleteReadingList,
  deleteSmartFilter,
  getBookmarks,
  getCollections,
  getCoverImageUrl,
  getReadingListDetail,
  getReadingLists,
  getWantToReadList,
  removeReadingListItem,
  reorderReadingListItems,
  reorderSmartFilters,
  updateReadingList,
  updateSmartFilter,
  type CollectionItem,
  type PageBookmark,
} from '@/api/library'
import { useLibraryStore } from '@/stores/library'
import type {
  AgeRating,
  PublicationStatus,
  ReadingListDetail,
  ReadingListSummary,
  Series,
  SmartFilterCriteria,
  SmartFilterItem,
} from '@/types/models'

type CollectionsTab = 'collections' | 'readingLists' | 'smartFilters' | 'wantToRead' | 'bookmarks'

const VALID_TABS = new Set<CollectionsTab>([
  'collections',
  'readingLists',
  'smartFilters',
  'wantToRead',
  'bookmarks',
])

const STATUS_LABELS: Record<PublicationStatus, string> = {
  ONGOING: '연재중',
  COMPLETED: '완결',
  HIATUS: '휴재',
}

const AGE_LABELS: Record<AgeRating, string> = {
  EVERYONE: '전체이용가',
  TEEN: '15세',
  MATURE: '17세',
  ADULT: '성인',
}

const READ_STATUS_LABELS: Record<string, string> = {
  UNREAD: '안 읽음',
  READING: '읽는 중',
  COMPLETED: '완독',
}

const SORT_LABELS: Record<string, string> = {
  recent: '최근순',
  title: '제목순',
  progress: '진행률순',
}

const route = useRoute()
const router = useRouter()
const libraryStore = useLibraryStore()

function parseTabQuery(raw: unknown): CollectionsTab {
  if (typeof raw === 'string' && VALID_TABS.has(raw as CollectionsTab)) {
    return raw as CollectionsTab
  }
  return 'collections'
}

const activeTab = ref<CollectionsTab>(parseTabQuery(route.query.tab))
const collections = ref<CollectionItem[]>([])
const readingLists = ref<ReadingListSummary[]>([])
const wantToReadList = ref<Series[]>([])
const bookmarks = ref<PageBookmark[]>([])

const newCollectionName = ref('')
const newReadingListName = ref('')
const newReadingListDesc = ref('')

const expandedListIds = ref<Record<number, boolean>>({})
const loadingListIds = ref<Record<number, boolean>>({})
const expandedListDetails = ref<Record<number, ReadingListDetail>>({})

const editingListId = ref<number | null>(null)
const editListName = ref('')
const editListDesc = ref('')

const loading = ref(false)
const feedback = ref<string | null>(null)
const errorFeedback = ref<string | null>(null)

const smartFilters = computed(() => libraryStore.smartFilters)

function setActiveTab(tab: CollectionsTab): void {
  activeTab.value = tab
  void router.replace({ query: { ...route.query, tab } })
}

watch(
  () => route.query.tab,
  (tab) => {
    activeTab.value = parseTabQuery(tab)
  },
)

function clearNotices(): void {
  feedback.value = null
  errorFeedback.value = null
}

async function loadAll(): Promise<void> {
  loading.value = true
  try {
    const librariesPromise =
      libraryStore.libraries.length === 0 ? libraryStore.fetchLibraries().catch(() => []) : Promise.resolve([])
    const [cols, rLists, , want, bms] = await Promise.all([
      getCollections(),
      getReadingLists(),
      libraryStore.fetchSmartFilters(),
      getWantToReadList(),
      getBookmarks(),
      librariesPromise,
    ])
    collections.value = cols
    readingLists.value = rLists
    wantToReadList.value = want
    bookmarks.value = bms
  } finally {
    loading.value = false
  }
}

async function handleCreateCollection(): Promise<void> {
  const name = newCollectionName.value.trim()
  if (!name) return
  clearNotices()
  try {
    const created = await createCollection(name)
    collections.value = [...collections.value, created]
    newCollectionName.value = ''
    feedback.value = `"${created.name}" 컬렉션이 생성되었습니다.`
  } catch (err) {
    if (isAxiosError(err) && err.response?.status === 409) {
      errorFeedback.value = '동일한 이름의 컬렉션이 이미 존재합니다.'
    } else {
      errorFeedback.value = '컬렉션 생성에 실패했습니다.'
    }
  }
}

async function handleDeleteCollection(col: CollectionItem): Promise<void> {
  if (!window.confirm(`"${col.name}" 컬렉션을 삭제하시겠습니까?`)) return
  clearNotices()
  try {
    await deleteCollection(col.id)
    collections.value = collections.value.filter((c) => c.id !== col.id)
    feedback.value = `"${col.name}" 컬렉션이 삭제되었습니다.`
  } catch {
    errorFeedback.value = '컬렉션 삭제에 실패했습니다.'
  }
}

async function handleCreateReadingList(): Promise<void> {
  const name = newReadingListName.value.trim()
  const description = newReadingListDesc.value.trim()
  if (!name) return
  clearNotices()
  try {
    const created = await createReadingList({
      name,
      description: description || undefined,
    })
    readingLists.value = [created, ...readingLists.value]
    newReadingListName.value = ''
    newReadingListDesc.value = ''
    feedback.value = `"${created.name}" 리딩 리스트가 생성되었습니다.`
  } catch (err) {
    if (isAxiosError(err) && err.response?.status === 409) {
      errorFeedback.value = '동일한 이름의 리딩 리스트가 이미 존재합니다.'
    } else {
      errorFeedback.value = '리딩 리스트 생성에 실패했습니다.'
    }
  }
}

function startEditReadingList(list: ReadingListSummary): void {
  editingListId.value = list.id
  editListName.value = list.name
  editListDesc.value = list.description ?? ''
}

function cancelEditReadingList(): void {
  editingListId.value = null
  editListName.value = ''
  editListDesc.value = ''
}

async function handleUpdateReadingList(listId: number): Promise<void> {
  const name = editListName.value.trim()
  const description = editListDesc.value.trim()
  if (!name) return
  clearNotices()
  try {
    const updated = await updateReadingList(listId, {
      name,
      description: description || undefined,
    })
    readingLists.value = readingLists.value.map((item) => (item.id === listId ? updated : item))
    if (expandedListDetails.value[listId]) {
      expandedListDetails.value = {
        ...expandedListDetails.value,
        [listId]: {
          ...expandedListDetails.value[listId],
          name: updated.name,
          description: updated.description,
          updatedAt: updated.updatedAt,
        },
      }
    }
    cancelEditReadingList()
    feedback.value = `"${updated.name}" 리딩 리스트가 수정되었습니다.`
  } catch (err) {
    if (isAxiosError(err) && err.response?.status === 409) {
      errorFeedback.value = '동일한 이름의 리딩 리스트가 이미 존재합니다.'
    } else {
      errorFeedback.value = '리딩 리스트 수정에 실패했습니다.'
    }
  }
}

async function handleDeleteReadingList(list: ReadingListSummary): Promise<void> {
  if (!window.confirm(`"${list.name}" 리딩 리스트를 삭제하시겠습니까?`)) return
  clearNotices()
  try {
    await deleteReadingList(list.id)
    readingLists.value = readingLists.value.filter((item) => item.id !== list.id)
    const nextExpanded = { ...expandedListIds.value }
    delete nextExpanded[list.id]
    expandedListIds.value = nextExpanded
    const nextDetails = { ...expandedListDetails.value }
    delete nextDetails[list.id]
    expandedListDetails.value = nextDetails
    if (editingListId.value === list.id) {
      cancelEditReadingList()
    }
    feedback.value = `"${list.name}" 리딩 리스트가 삭제되었습니다.`
  } catch {
    errorFeedback.value = '리딩 리스트 삭제에 실패했습니다.'
  }
}

async function fetchReadingListDetailCached(listId: number, force = false): Promise<ReadingListDetail | null> {
  if (!force && expandedListDetails.value[listId]) {
    return expandedListDetails.value[listId]
  }
  loadingListIds.value = { ...loadingListIds.value, [listId]: true }
  try {
    const detail = await getReadingListDetail(listId)
    expandedListDetails.value = { ...expandedListDetails.value, [listId]: detail }
    return detail
  } catch {
    errorFeedback.value = '리딩 리스트 상세 항목을 불러오지 못했습니다.'
    return null
  } finally {
    loadingListIds.value = { ...loadingListIds.value, [listId]: false }
  }
}

async function toggleReadingListExpand(listId: number): Promise<void> {
  const nextOpen = !expandedListIds.value[listId]
  expandedListIds.value = { ...expandedListIds.value, [listId]: nextOpen }
  if (nextOpen) {
    await fetchReadingListDetailCached(listId, true)
  }
}

async function handleContinueReadingList(list: ReadingListSummary): Promise<void> {
  if (list.itemCount === 0) return
  clearNotices()
  const detail = await fetchReadingListDetailCached(list.id)
  if (!detail) return
  const resumeId = detail.resumeChapterId ?? detail.items[0]?.chapter.id
  if (!resumeId) {
    errorFeedback.value = '이어 읽을 수 있는 화가 없습니다.'
    return
  }
  void router.push({
    path: `/reader/${resumeId}`,
    query: { readingListId: String(list.id) },
  })
}

function syncReadingListSummary(detail: ReadingListDetail): void {
  readingLists.value = readingLists.value.map((summary) =>
    summary.id === detail.id
      ? {
          ...summary,
          itemCount: detail.itemCount,
          completedCount: detail.completedCount,
          updatedAt: detail.updatedAt,
          coverPath:
            detail.items.length === 0
              ? null
              : detail.items[0]?.chapter.coverPath ?? summary.coverPath,
        }
      : summary,
  )
}

async function handleMoveReadingListItem(
  listId: number,
  index: number,
  direction: -1 | 1,
): Promise<void> {
  const detail = expandedListDetails.value[listId]
  if (!detail) return
  const targetIndex = index + direction
  if (targetIndex < 0 || targetIndex >= detail.items.length) return
  clearNotices()

  const chapterIds = detail.items.map((item) => item.chapter.id)
  const currentId = chapterIds[index]
  const targetId = chapterIds[targetIndex]
  if (currentId === undefined || targetId === undefined) return
  chapterIds[index] = targetId
  chapterIds[targetIndex] = currentId

  try {
    const updated = await reorderReadingListItems(listId, chapterIds)
    expandedListDetails.value = { ...expandedListDetails.value, [listId]: updated }
    syncReadingListSummary(updated)
  } catch {
    errorFeedback.value = '리딩 리스트 항목 순서 변경에 실패했습니다.'
  }
}

async function handleRemoveReadingListItem(listId: number, chapterId: number): Promise<void> {
  clearNotices()
  try {
    const updated = await removeReadingListItem(listId, chapterId)
    expandedListDetails.value = { ...expandedListDetails.value, [listId]: updated }
    syncReadingListSummary(updated)
  } catch {
    errorFeedback.value = '리딩 리스트 항목 제거에 실패했습니다.'
  }
}

function openReadingListChapter(listId: number, chapterId: number): void {
  void router.push({
    path: `/reader/${chapterId}`,
    query: { readingListId: String(listId) },
  })
}

function formatSmartFilterChips(criteria: SmartFilterCriteria): string[] {
  const chips: string[] = []
  if (criteria.libraryId != null) {
    const libName =
      libraryStore.libraries.find((lib) => lib.id === criteria.libraryId)?.name ??
      `#${criteria.libraryId}`
    chips.push(`라이브러리: ${libName}`)
  }
  if (criteria.readStatus && criteria.readStatus !== 'ALL') {
    chips.push(`독서: ${READ_STATUS_LABELS[criteria.readStatus] ?? criteria.readStatus}`)
  }
  if (criteria.statuses && criteria.statuses.length > 0) {
    chips.push(
      `상태: ${criteria.statuses.map((s) => STATUS_LABELS[s] ?? s).join(', ')}`,
    )
  }
  if (criteria.ageRatings && criteria.ageRatings.length > 0) {
    chips.push(
      `등급: ${criteria.ageRatings.map((a) => AGE_LABELS[a] ?? a).join(', ')}`,
    )
  }
  if (criteria.tags && criteria.tags.length > 0) {
    chips.push(`태그: ${criteria.tags.map((t) => `#${t}`).join(', ')}`)
  }
  if (criteria.query && criteria.query.trim()) {
    chips.push(`검색어: ${criteria.query.trim()}`)
  }
  if (criteria.cacheOnly) {
    chips.push('로컬 캐시 전용')
  }
  if (criteria.sort) {
    chips.push(`정렬: ${SORT_LABELS[criteria.sort] ?? criteria.sort}`)
  }
  if (chips.length === 0) {
    chips.push('전체 조건')
  }
  return chips
}

async function handleTogglePinSmartFilter(filter: SmartFilterItem): Promise<void> {
  clearNotices()
  try {
    const nextPinned = !filter.pinned
    await updateSmartFilter(filter.id, { pinned: nextPinned })
    await libraryStore.fetchSmartFilters()
    feedback.value = nextPinned
      ? `"${filter.name}" 필터를 대시보드 선반에 고정했습니다.`
      : `"${filter.name}" 필터의 대시보드 고정을 해제했습니다.`
  } catch {
    errorFeedback.value = '스마트 필터 고정 상태 변경에 실패했습니다.'
  }
}

async function handleMoveSmartFilter(index: number, direction: -1 | 1): Promise<void> {
  const list = libraryStore.smartFilters
  const targetIndex = index + direction
  if (targetIndex < 0 || targetIndex >= list.length) return
  clearNotices()

  const ids = list.map((f) => f.id)
  const currentId = ids[index]
  const targetId = ids[targetIndex]
  if (currentId === undefined || targetId === undefined) return
  ids[index] = targetId
  ids[targetIndex] = currentId

  try {
    const updated = await reorderSmartFilters(ids)
    libraryStore.smartFilters = updated
  } catch {
    errorFeedback.value = '스마트 필터 순서 변경에 실패했습니다.'
  }
}

function openSmartFilterInLibrary(filterId: number): void {
  void router.push({ path: '/library', query: { smartFilterId: String(filterId) } })
}

async function handleDeleteSmartFilter(filter: SmartFilterItem): Promise<void> {
  if (!window.confirm(`"${filter.name}" 스마트 필터를 삭제하시겠습니까?`)) return
  clearNotices()
  try {
    await deleteSmartFilter(filter.id)
    await libraryStore.fetchSmartFilters()
    feedback.value = `"${filter.name}" 스마트 필터가 삭제되었습니다.`
  } catch {
    errorFeedback.value = '스마트 필터 삭제에 실패했습니다.'
  }
}

async function handleDeleteBookmark(bm: PageBookmark): Promise<void> {
  clearNotices()
  try {
    await deleteBookmark(bm.id)
    bookmarks.value = bookmarks.value.filter((b) => b.id !== bm.id)
  } catch {
    errorFeedback.value = '북마크 삭제에 실패했습니다.'
  }
}

function openSeries(series: Series): void {
  void router.push(`/series/${series.id}`)
}

function openBookmark(bm: PageBookmark): void {
  void router.push(`/reader/${bm.chapterId}?page=${bm.pageNumber}`)
}

onMounted(() => {
  void loadAll()
})
</script>

<template>
  <section class="space-y-5 text-[var(--text-xs)]">
    <div class="flex flex-wrap items-center justify-between gap-2">
      <h1 class="text-[var(--text-base)] font-semibold">컬렉션 · 읽기 목록</h1>
    </div>

    <!-- 5-Tab Bar -->
    <div
      class="flex items-center gap-5 overflow-x-auto no-scrollbar whitespace-nowrap border-b border-[var(--border)] text-[var(--text-sm)]"
      role="tablist"
    >
      <button
        type="button"
        role="tab"
        :aria-selected="activeTab === 'collections'"
        class="pb-2.5 border-b-2 transition-colors shrink-0"
        :class="
          activeTab === 'collections'
            ? 'border-[var(--primary)] font-semibold text-[var(--foreground)]'
            : 'border-transparent text-[var(--muted-foreground)] hover:text-[var(--foreground)]'
        "
        @click="setActiveTab('collections')"
      >
        컬렉션 (<span class="tabular-nums">{{ collections.length }}</span>)
      </button>
      <button
        type="button"
        role="tab"
        :aria-selected="activeTab === 'readingLists'"
        class="pb-2.5 border-b-2 transition-colors shrink-0"
        :class="
          activeTab === 'readingLists'
            ? 'border-[var(--primary)] font-semibold text-[var(--foreground)]'
            : 'border-transparent text-[var(--muted-foreground)] hover:text-[var(--foreground)]'
        "
        @click="setActiveTab('readingLists')"
      >
        리딩 리스트 (<span class="tabular-nums">{{ readingLists.length }}</span>)
      </button>
      <button
        type="button"
        role="tab"
        :aria-selected="activeTab === 'smartFilters'"
        class="pb-2.5 border-b-2 transition-colors shrink-0"
        :class="
          activeTab === 'smartFilters'
            ? 'border-[var(--primary)] font-semibold text-[var(--foreground)]'
            : 'border-transparent text-[var(--muted-foreground)] hover:text-[var(--foreground)]'
        "
        @click="setActiveTab('smartFilters')"
      >
        스마트 필터 (<span class="tabular-nums">{{ smartFilters.length }}</span>)
      </button>
      <button
        type="button"
        role="tab"
        :aria-selected="activeTab === 'wantToRead'"
        class="pb-2.5 border-b-2 transition-colors shrink-0"
        :class="
          activeTab === 'wantToRead'
            ? 'border-[var(--primary)] font-semibold text-[var(--foreground)]'
            : 'border-transparent text-[var(--muted-foreground)] hover:text-[var(--foreground)]'
        "
        @click="setActiveTab('wantToRead')"
      >
        읽고 싶어요 (<span class="tabular-nums">{{ wantToReadList.length }}</span>)
      </button>
      <button
        type="button"
        role="tab"
        :aria-selected="activeTab === 'bookmarks'"
        class="pb-2.5 border-b-2 transition-colors shrink-0"
        :class="
          activeTab === 'bookmarks'
            ? 'border-[var(--primary)] font-semibold text-[var(--foreground)]'
            : 'border-transparent text-[var(--muted-foreground)] hover:text-[var(--foreground)]'
        "
        @click="setActiveTab('bookmarks')"
      >
        북마크 (<span class="tabular-nums">{{ bookmarks.length }}</span>)
      </button>
    </div>

    <div
      v-if="feedback"
      class="p-2.5 rounded-[var(--radius-md)] border text-[var(--text-xs)] flex items-center justify-between gap-2"
      style="
        background-color: var(--info-subtle);
        border-color: var(--info-border);
        color: var(--info-foreground);
      "
    >
      <span>{{ feedback }}</span>
      <button
        type="button"
        class="p-1 rounded-[var(--radius-sm)] hover:bg-black/10 shrink-0"
        title="닫기"
        aria-label="닫기"
        @click="feedback = null"
      >
        <AppIcon name="close" :size="14" />
      </button>
    </div>

    <div
      v-if="errorFeedback"
      class="p-2.5 rounded-[var(--radius-md)] border text-[var(--text-xs)] flex items-center justify-between gap-2"
      style="
        background-color: var(--danger-subtle);
        border-color: var(--danger-border);
        color: var(--danger-foreground);
      "
    >
      <span>{{ errorFeedback }}</span>
      <button
        type="button"
        class="p-1 rounded-[var(--radius-sm)] hover:bg-black/10 shrink-0"
        title="닫기"
        aria-label="닫기"
        @click="errorFeedback = null"
      >
        <AppIcon name="close" :size="14" />
      </button>
    </div>

    <!-- Tab 1: Collections -->
    <div v-if="activeTab === 'collections'" class="space-y-5">
      <form class="flex items-center gap-2 max-w-md" @submit.prevent="handleCreateCollection">
        <input
          v-model="newCollectionName"
          type="text"
          placeholder="새 컬렉션 이름..."
          class="flex-1 h-8 px-2.5 rounded-[var(--radius-sm)] bg-[var(--card)] border border-[var(--border)] text-[var(--foreground)] placeholder-[var(--placeholder)]"
        />
        <button
          type="submit"
          class="w-8 h-8 rounded-[var(--radius-sm)] bg-[var(--primary)] hover:bg-[var(--primary-hover)] text-[var(--primary-foreground)] inline-flex items-center justify-center shrink-0"
          title="생성"
          aria-label="생성"
        >
          <AppIcon name="plus" :size="15" />
        </button>
      </form>

      <div
        v-for="col in collections"
        :key="col.id"
        class="p-4 rounded-[var(--radius-lg)] bg-[var(--card)] border border-[var(--border)] space-y-3"
      >
        <div class="flex items-center justify-between gap-2">
          <div class="font-semibold text-[var(--text-sm)]">
            {{ col.name }}
            <span class="ml-1.5 text-[var(--text-2xs)] font-normal text-[var(--muted-foreground)] tabular-nums">
              ({{ col.seriesCount }}개 작품)
            </span>
          </div>
          <button
            type="button"
            class="w-7 h-7 rounded-[var(--radius-sm)] border border-[var(--danger-border)] text-[var(--danger-foreground)] hover:bg-[var(--danger-subtle)] inline-flex items-center justify-center"
            title="컬렉션 삭제"
            aria-label="컬렉션 삭제"
            @click="handleDeleteCollection(col)"
          >
            <AppIcon name="trash" :size="14" />
          </button>
        </div>

        <div v-if="col.series.length > 0" class="grid grid-cols-2 sm:grid-cols-4 md:grid-cols-6 gap-3">
          <SeriesCard
            v-for="s in col.series"
            :key="s.id"
            variant="compact"
            :series="s"
            :cover-url="getCoverImageUrl(s.coverPath, s.updatedAt)"
            @open="openSeries(s)"
            @open-detail="openSeries(s)"
          />
        </div>
        <div v-else class="text-[var(--muted-foreground)] py-2">
          추가된 작품이 없습니다.
        </div>
      </div>

      <div
        v-if="!loading && collections.length === 0"
        class="p-8 text-center rounded-[var(--radius-lg)] bg-[var(--card)] border border-[var(--border)] text-[var(--muted-foreground)]"
      >
        생성된 컬렉션이 없습니다.
      </div>
    </div>

    <!-- Tab 2: Reading Lists -->
    <div v-else-if="activeTab === 'readingLists'" class="space-y-5">
      <form
        class="flex flex-wrap items-center gap-2 max-w-2xl"
        @submit.prevent="handleCreateReadingList"
      >
        <input
          v-model="newReadingListName"
          type="text"
          placeholder="새 리딩 리스트 이름..."
          class="flex-1 min-w-[180px] h-8 px-2.5 rounded-[var(--radius-sm)] bg-[var(--card)] border border-[var(--border)] text-[var(--foreground)] placeholder-[var(--placeholder)]"
        />
        <input
          v-model="newReadingListDesc"
          type="text"
          placeholder="설명 (선택)..."
          class="flex-1 min-w-[180px] h-8 px-2.5 rounded-[var(--radius-sm)] bg-[var(--card)] border border-[var(--border)] text-[var(--foreground)] placeholder-[var(--placeholder)]"
        />
        <button
          type="submit"
          class="w-8 h-8 rounded-[var(--radius-sm)] bg-[var(--primary)] hover:bg-[var(--primary-hover)] text-[var(--primary-foreground)] inline-flex items-center justify-center shrink-0"
          title="생성"
          aria-label="생성"
        >
          <AppIcon name="plus" :size="15" />
        </button>
      </form>

      <div
        v-for="list in readingLists"
        :key="list.id"
        class="p-4 rounded-[var(--radius-lg)] bg-[var(--card)] border border-[var(--border)]"
      >
        <!-- Header -->
        <div class="flex flex-wrap items-center justify-between gap-3">
          <div class="flex items-center gap-3 min-w-0 flex-1">
            <div
              v-if="list.coverPath && getCoverImageUrl(list.coverPath, list.updatedAt)"
              class="w-10 h-[60px] rounded-[var(--radius-sm)] overflow-hidden bg-[var(--bg-subtle)] shrink-0"
            >
              <img
                :src="getCoverImageUrl(list.coverPath, list.updatedAt)!"
                :alt="list.name"
                loading="lazy"
                class="w-full h-full object-cover"
              />
            </div>
            <div class="min-w-0 space-y-0.5">
              <div class="font-semibold text-[var(--text-sm)] truncate">
                {{ list.name }}
              </div>
              <div
                v-if="list.description"
                class="text-[var(--text-2xs)] text-[var(--muted-foreground)] line-clamp-2"
              >
                {{ list.description }}
              </div>
              <div class="text-[var(--text-2xs)] text-[var(--muted-foreground)] tabular-nums">
                {{ list.completedCount }}/{{ list.itemCount }}화 완독
              </div>
            </div>
          </div>

          <div class="flex flex-wrap items-center gap-1.5 shrink-0">
            <button
              type="button"
              :disabled="list.itemCount === 0"
              class="w-7 h-7 rounded-[var(--radius-sm)] bg-[var(--primary)] hover:bg-[var(--primary-hover)] text-[var(--primary-foreground)] inline-flex items-center justify-center disabled:opacity-40 disabled:cursor-not-allowed"
              title="이어 읽기"
              aria-label="이어 읽기"
              @click="handleContinueReadingList(list)"
            >
              <AppIcon name="play" :size="13" />
            </button>
            <button
              type="button"
              class="w-7 h-7 rounded-[var(--radius-sm)] border border-[var(--border)] bg-[var(--background)] hover:bg-[var(--card-hover)] text-[var(--muted-foreground)] hover:text-[var(--foreground)] inline-flex items-center justify-center"
              :title="expandedListIds[list.id] ? '접기' : '항목 보기'"
              :aria-label="expandedListIds[list.id] ? '접기' : '항목 보기'"
              @click="toggleReadingListExpand(list.id)"
            >
              <AppIcon :name="expandedListIds[list.id] ? 'chevron-up' : 'chevron-down'" :size="14" />
            </button>
            <button
              type="button"
              class="w-7 h-7 rounded-[var(--radius-sm)] border border-[var(--border)] bg-[var(--background)] hover:bg-[var(--card-hover)] text-[var(--muted-foreground)] hover:text-[var(--foreground)] inline-flex items-center justify-center"
              :title="editingListId === list.id ? '취소' : '편집'"
              :aria-label="editingListId === list.id ? '취소' : '편집'"
              @click="
                editingListId === list.id ? cancelEditReadingList() : startEditReadingList(list)
              "
            >
              <AppIcon :name="editingListId === list.id ? 'close' : 'edit'" :size="14" />
            </button>
            <button
              type="button"
              class="w-7 h-7 rounded-[var(--radius-sm)] border border-[var(--danger-border)] text-[var(--danger-foreground)] hover:bg-[var(--danger-subtle)] inline-flex items-center justify-center"
              title="삭제"
              aria-label="삭제"
              @click="handleDeleteReadingList(list)"
            >
              <AppIcon name="trash" :size="14" />
            </button>
          </div>
        </div>

        <!-- Inline Edit Form -->
        <form
          v-if="editingListId === list.id"
          class="mt-3 pt-3 border-t border-[var(--card-border)] flex flex-wrap items-center gap-2"
          @submit.prevent="handleUpdateReadingList(list.id)"
        >
          <input
            v-model="editListName"
            type="text"
            placeholder="리딩 리스트 이름..."
            class="flex-1 min-w-[160px] h-8 px-2.5 rounded-[var(--radius-sm)] bg-[var(--background)] border border-[var(--border)] text-[var(--foreground)]"
          />
          <input
            v-model="editListDesc"
            type="text"
            placeholder="설명 (선택)..."
            class="flex-1 min-w-[160px] h-8 px-2.5 rounded-[var(--radius-sm)] bg-[var(--background)] border border-[var(--border)] text-[var(--foreground)]"
          />
          <button
            type="submit"
            class="h-8 px-3 rounded-[var(--radius-sm)] bg-[var(--primary)] hover:bg-[var(--primary-hover)] text-[var(--primary-foreground)] font-medium"
          >
            저장
          </button>
        </form>

        <!-- Expanded Items -->
        <div
          v-if="expandedListIds[list.id]"
          class="mt-3 pt-2 border-t border-[var(--card-border)]"
        >
          <div
            v-if="loadingListIds[list.id] && !expandedListDetails[list.id]"
            class="py-3 text-[var(--muted-foreground)]"
          >
            항목을 불러오는 중입니다...
          </div>
          <div
            v-else-if="
              expandedListDetails[list.id] && expandedListDetails[list.id]!.items.length === 0
            "
            class="py-3 text-[var(--muted-foreground)]"
          >
            추가된 화가 없습니다.
          </div>
          <div
            v-else-if="expandedListDetails[list.id]"
            class="divide-y divide-[var(--card-border)]"
          >
            <div
              v-for="(item, idx) in expandedListDetails[list.id]!.items"
              :key="item.itemId"
              class="py-2.5 flex flex-wrap items-center justify-between gap-2"
            >
              <button
                type="button"
                class="min-w-0 flex-1 text-left flex items-center gap-2.5 hover:text-[var(--link)] transition-colors"
                @click="openReadingListChapter(list.id, item.chapter.id)"
              >
                <span class="text-[var(--text-2xs)] font-mono-code text-[var(--muted-foreground)] tabular-nums shrink-0">
                  #{{ item.sortOrder + 1 }}
                </span>
                <span class="min-w-0 truncate font-medium">
                  {{ item.seriesTitle }}
                  <span v-if="item.volumeName" class="text-[var(--muted-foreground)] font-normal">
                    ({{ item.volumeName }})
                  </span>
                  — {{ item.chapter.title }}
                </span>
              </button>

              <div class="flex items-center gap-1.5 shrink-0">
                <span
                  v-if="item.progress?.isCompleted"
                  class="px-1.5 py-0.5 rounded-[var(--radius-sm)] border text-[var(--text-2xs)] font-medium"
                  style="
                    background-color: var(--success-subtle);
                    border-color: var(--success-border);
                    color: var(--success-foreground);
                  "
                >
                  완독
                </span>
                <span
                  v-else
                  class="px-1.5 py-0.5 rounded-[var(--radius-sm)] bg-[var(--bg-subtle)] border border-[var(--card-border)] text-[var(--text-2xs)] text-[var(--muted-foreground)] tabular-nums"
                >
                  {{ item.progress?.currentPage ?? 0 }}/{{ item.chapter.totalPages }}p
                </span>

                <button
                  type="button"
                  :disabled="idx === 0"
                  class="w-7 h-7 rounded-[var(--radius-sm)] border border-[var(--border)] bg-[var(--background)] hover:bg-[var(--card-hover)] inline-flex items-center justify-center disabled:opacity-40 disabled:cursor-not-allowed"
                  title="위로"
                  aria-label="위로"
                  @click="handleMoveReadingListItem(list.id, idx, -1)"
                >
                  <AppIcon name="chevron-up" :size="14" />
                </button>
                <button
                  type="button"
                  :disabled="idx === expandedListDetails[list.id]!.items.length - 1"
                  class="w-7 h-7 rounded-[var(--radius-sm)] border border-[var(--border)] bg-[var(--background)] hover:bg-[var(--card-hover)] inline-flex items-center justify-center disabled:opacity-40 disabled:cursor-not-allowed"
                  title="아래로"
                  aria-label="아래로"
                  @click="handleMoveReadingListItem(list.id, idx, 1)"
                >
                  <AppIcon name="chevron-down" :size="14" />
                </button>
                <button
                  type="button"
                  class="w-7 h-7 rounded-[var(--radius-sm)] border border-[var(--danger-border)] text-[var(--danger-foreground)] hover:bg-[var(--danger-subtle)] inline-flex items-center justify-center"
                  title="제거"
                  aria-label="제거"
                  @click="handleRemoveReadingListItem(list.id, item.chapter.id)"
                >
                  <AppIcon name="close" :size="14" />
                </button>
              </div>
            </div>
          </div>
        </div>
      </div>

      <div
        v-if="!loading && readingLists.length === 0"
        class="p-8 text-center rounded-[var(--radius-lg)] bg-[var(--card)] border border-[var(--border)] text-[var(--muted-foreground)]"
      >
        생성된 리딩 리스트가 없습니다.
      </div>
    </div>

    <!-- Tab 3: Smart Filters -->
    <div v-else-if="activeTab === 'smartFilters'" class="space-y-4">
      <div
        v-if="smartFilters.length > 0"
        class="rounded-[var(--radius-lg)] bg-[var(--card)] border border-[var(--border)] divide-y divide-[var(--card-border)]"
      >
        <div
          v-for="(filter, idx) in smartFilters"
          :key="filter.id"
          class="p-4 flex flex-wrap items-center justify-between gap-3"
        >
          <div class="min-w-0 flex-1 space-y-1.5">
            <div class="flex items-center gap-2 min-w-0">
              <span class="font-semibold text-[var(--text-sm)] truncate">{{ filter.name }}</span>
              <span
                v-if="filter.pinned"
                class="px-1.5 py-0.5 rounded-[var(--radius-sm)] border text-[var(--text-2xs)] font-medium shrink-0"
                style="
                  background-color: var(--primary-subtle);
                  border-color: var(--primary-border);
                  color: var(--link);
                "
              >
                대시보드 고정됨
              </span>
            </div>
            <div class="flex flex-wrap items-center gap-1.5">
              <span
                v-for="(chip, cIdx) in formatSmartFilterChips(filter.criteria)"
                :key="cIdx"
                class="px-2 py-0.5 rounded-[var(--radius-sm)] bg-[var(--background)] border border-[var(--card-border)] text-[var(--text-2xs)] text-[var(--muted-foreground)]"
              >
                {{ chip }}
              </span>
            </div>
          </div>

          <div class="flex flex-wrap items-center gap-1.5 shrink-0">
            <button
              type="button"
              class="w-7 h-7 rounded-[var(--radius-sm)] border inline-flex items-center justify-center transition-colors"
              :class="
                filter.pinned
                  ? 'bg-[var(--primary-subtle)] border-[var(--primary-border)] text-[var(--link)]'
                  : 'bg-[var(--background)] border-[var(--border)] text-[var(--muted-foreground)] hover:text-[var(--foreground)]'
              "
              :title="filter.pinned ? '대시보드 고정 해제' : '대시보드 고정'"
              :aria-label="filter.pinned ? '대시보드 고정 해제' : '대시보드 고정'"
              @click="handleTogglePinSmartFilter(filter)"
            >
              <AppIcon name="pin" :size="14" />
            </button>
            <button
              type="button"
              :disabled="idx === 0"
              class="w-7 h-7 rounded-[var(--radius-sm)] border border-[var(--border)] bg-[var(--background)] hover:bg-[var(--card-hover)] inline-flex items-center justify-center disabled:opacity-40 disabled:cursor-not-allowed"
              title="위로"
              aria-label="위로"
              @click="handleMoveSmartFilter(idx, -1)"
            >
              <AppIcon name="chevron-up" :size="14" />
            </button>
            <button
              type="button"
              :disabled="idx === smartFilters.length - 1"
              class="w-7 h-7 rounded-[var(--radius-sm)] border border-[var(--border)] bg-[var(--background)] hover:bg-[var(--card-hover)] inline-flex items-center justify-center disabled:opacity-40 disabled:cursor-not-allowed"
              title="아래로"
              aria-label="아래로"
              @click="handleMoveSmartFilter(idx, 1)"
            >
              <AppIcon name="chevron-down" :size="14" />
            </button>
            <button
              type="button"
              class="w-7 h-7 rounded-[var(--radius-sm)] bg-[var(--primary)] hover:bg-[var(--primary-hover)] text-[var(--primary-foreground)] inline-flex items-center justify-center"
              title="서재에서 열기"
              aria-label="서재에서 열기"
              @click="openSmartFilterInLibrary(filter.id)"
            >
              <AppIcon name="external-link" :size="14" />
            </button>
            <button
              type="button"
              class="w-7 h-7 rounded-[var(--radius-sm)] border border-[var(--danger-border)] text-[var(--danger-foreground)] hover:bg-[var(--danger-subtle)] inline-flex items-center justify-center"
              title="삭제"
              aria-label="삭제"
              @click="handleDeleteSmartFilter(filter)"
            >
              <AppIcon name="trash" :size="14" />
            </button>
          </div>
        </div>
      </div>

      <div
        v-else-if="!loading"
        class="p-8 text-center rounded-[var(--radius-lg)] bg-[var(--card)] border border-[var(--border)] text-[var(--muted-foreground)] space-y-3"
      >
        <p>저장된 스마트 필터가 없습니다.</p>
        <div>
          <RouterLink
            to="/library"
            class="inline-flex items-center px-3 py-1.5 rounded-[var(--radius-sm)] bg-[var(--primary)] hover:bg-[var(--primary-hover)] text-[var(--primary-foreground)] font-medium"
          >
            서재로 이동
          </RouterLink>
        </div>
      </div>
    </div>

    <!-- Tab 4: Want to Read -->
    <div v-else-if="activeTab === 'wantToRead'">
      <div
        v-if="wantToReadList.length > 0"
        class="grid grid-cols-2 sm:grid-cols-4 md:grid-cols-5 lg:grid-cols-6 gap-3.5"
      >
        <SeriesCard
          v-for="s in wantToReadList"
          :key="s.id"
          variant="compact"
          :series="s"
          :cover-url="getCoverImageUrl(s.coverPath, s.updatedAt)"
          @open="openSeries(s)"
          @open-detail="openSeries(s)"
        />
      </div>
      <div
        v-else
        class="p-8 text-center rounded-[var(--radius-lg)] bg-[var(--card)] border border-[var(--border)] text-[var(--muted-foreground)]"
      >
        "읽고 싶어요"로 등록한 작품이 없습니다.
      </div>
    </div>

    <!-- Tab 5: Bookmarks -->
    <div v-else>
      <div
        v-if="bookmarks.length > 0"
        class="rounded-[var(--radius-lg)] bg-[var(--card)] border border-[var(--border)] divide-y divide-[var(--card-border)]"
      >
        <div
          v-for="bm in bookmarks"
          :key="bm.id"
          class="p-3.5 flex items-center justify-between gap-3 hover:bg-[var(--card-hover)] cursor-pointer"
          @click="openBookmark(bm)"
        >
          <div class="min-w-0">
            <div class="font-semibold truncate">
              {{ bm.seriesTitle }} — {{ bm.chapterTitle }}
            </div>
            <div class="text-[var(--text-2xs)] text-[var(--muted-foreground)] mt-0.5 tabular-nums">
              {{ bm.pageNumber }}페이지
              <span v-if="bm.label"> · {{ bm.label }}</span>
            </div>
          </div>
          <button
            type="button"
            class="w-7 h-7 rounded-[var(--radius-sm)] border border-[var(--danger-border)] text-[var(--danger-foreground)] hover:bg-[var(--danger-subtle)] inline-flex items-center justify-center shrink-0"
            title="북마크 삭제"
            aria-label="북마크 삭제"
            @click.stop="handleDeleteBookmark(bm)"
          >
            <AppIcon name="trash" :size="14" />
          </button>
        </div>
      </div>
      <div
        v-else
        class="p-8 text-center rounded-[var(--radius-lg)] bg-[var(--card)] border border-[var(--border)] text-[var(--muted-foreground)]"
      >
        저장된 북마크가 없습니다.
      </div>
    </div>
  </section>
</template>
