<script setup lang="ts">
import { isAxiosError } from 'axios'
import { computed, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import SeriesCard from '@/components/SeriesCard.vue'
import AppIcon from '@/components/AppIcon.vue'
import ConfirmModal from '@/components/ConfirmModal.vue'
import ReadingListsTab from '@/components/collections/ReadingListsTab.vue'
import SmartFiltersTab from '@/components/collections/SmartFiltersTab.vue'
import WantToReadTab from '@/components/collections/WantToReadTab.vue'
import BookmarksTab from '@/components/collections/BookmarksTab.vue'
import {
  createCollection,
  deleteBookmark,
  deleteCollection,
  deleteReadingList,
  deleteSmartFilter,
  getBookmarks,
  getCollections,
  getCoverImageUrl,
  getReadingLists,
  getWantToReadList,
  type CollectionItem,
  type PageBookmark,
} from '@/api/library'
import { useLibraryStore } from '@/stores/library'
import { extractApiErrorMessage } from '@/utils/error'
import type { ReadingListSummary, Series, SmartFilterItem } from '@/types/models'

type CollectionsTab = 'collections' | 'readingLists' | 'smartFilters' | 'wantToRead' | 'bookmarks'

interface PendingConfirm {
  title: string
  message: string
  confirmLabel: string
  onConfirm: () => Promise<void>
}

const VALID_TABS = new Set<CollectionsTab>([
  'collections',
  'readingLists',
  'smartFilters',
  'wantToRead',
  'bookmarks',
])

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
const loading = ref(false)
const feedback = ref<string | null>(null)
const errorFeedback = ref<string | null>(null)

const pendingConfirm = ref<PendingConfirm | null>(null)
const confirming = ref(false)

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

async function handleConfirmAction(): Promise<void> {
  if (!pendingConfirm.value || confirming.value) return
  confirming.value = true
  try {
    await pendingConfirm.value.onConfirm()
    pendingConfirm.value = null
  } finally {
    confirming.value = false
  }
}

async function loadAll(): Promise<void> {
  loading.value = true
  errorFeedback.value = null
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
  } catch (err) {
    errorFeedback.value = extractApiErrorMessage(err, '컬렉션 및 읽기 목록을 불러오지 못했습니다.')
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

function requestDeleteCollection(col: CollectionItem): void {
  pendingConfirm.value = {
    title: '컬렉션 삭제',
    message: `"${col.name}" 컬렉션을 삭제하시겠습니까?`,
    confirmLabel: '삭제',
    onConfirm: async () => {
      clearNotices()
      try {
        await deleteCollection(col.id)
        collections.value = collections.value.filter((c) => c.id !== col.id)
        feedback.value = `"${col.name}" 컬렉션이 삭제되었습니다.`
      } catch {
        errorFeedback.value = '컬렉션 삭제에 실패했습니다.'
      }
    },
  }
}

function requestDeleteReadingList(list: ReadingListSummary): void {
  pendingConfirm.value = {
    title: '리딩 리스트 삭제',
    message: `"${list.name}" 리딩 리스트를 삭제하시겠습니까?`,
    confirmLabel: '삭제',
    onConfirm: async () => {
      clearNotices()
      try {
        await deleteReadingList(list.id)
        readingLists.value = readingLists.value.filter((item) => item.id !== list.id)
        feedback.value = `"${list.name}" 리딩 리스트가 삭제되었습니다.`
      } catch {
        errorFeedback.value = '리딩 리스트 삭제에 실패했습니다.'
      }
    },
  }
}

function requestDeleteSmartFilter(filter: SmartFilterItem): void {
  pendingConfirm.value = {
    title: '스마트 필터 삭제',
    message: `"${filter.name}" 스마트 필터를 삭제하시겠습니까?`,
    confirmLabel: '삭제',
    onConfirm: async () => {
      clearNotices()
      try {
        await deleteSmartFilter(filter.id)
        await libraryStore.fetchSmartFilters()
        feedback.value = `"${filter.name}" 스마트 필터가 삭제되었습니다.`
      } catch {
        errorFeedback.value = '스마트 필터 삭제에 실패했습니다.'
      }
    },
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
          aria-label="새 컬렉션 이름"
          placeholder="새 컬렉션 이름..."
          class="flex-1 h-9 sm:h-8 px-2.5 rounded-[var(--radius-sm)] bg-[var(--card)] border border-[var(--border)] text-[var(--foreground)] placeholder-[var(--placeholder)]"
        />
        <button
          type="submit"
          class="w-9 h-9 sm:w-8 sm:h-8 rounded-[var(--radius-sm)] bg-[var(--primary)] hover:bg-[var(--primary-hover)] text-[var(--primary-foreground)] inline-flex items-center justify-center shrink-0"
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
            class="w-9 h-9 sm:w-7 sm:h-7 rounded-[var(--radius-sm)] border border-[var(--danger-border)] text-[var(--danger-foreground)] hover:bg-[var(--danger-subtle)] inline-flex items-center justify-center"
            title="컬렉션 삭제"
            aria-label="컬렉션 삭제"
            @click="requestDeleteCollection(col)"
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
    <ReadingListsTab
      v-else-if="activeTab === 'readingLists'"
      v-model:reading-lists="readingLists"
      :loading="loading"
      @request-delete="requestDeleteReadingList"
      @feedback="feedback = $event"
      @error="errorFeedback = $event"
      @clear-notices="clearNotices"
    />

    <!-- Tab 3: Smart Filters -->
    <SmartFiltersTab
      v-else-if="activeTab === 'smartFilters'"
      :loading="loading"
      @request-delete="requestDeleteSmartFilter"
      @feedback="feedback = $event"
      @error="errorFeedback = $event"
      @clear-notices="clearNotices"
    />

    <!-- Tab 4: Want to Read -->
    <WantToReadTab
      v-else-if="activeTab === 'wantToRead'"
      :items="wantToReadList"
      @open-series="openSeries"
    />

    <!-- Tab 5: Bookmarks -->
    <BookmarksTab
      v-else
      :bookmarks="bookmarks"
      @open-bookmark="openBookmark"
      @delete-bookmark="handleDeleteBookmark"
    />

    <ConfirmModal
      :open="pendingConfirm !== null"
      :title="pendingConfirm?.title ?? ''"
      :message="pendingConfirm?.message ?? ''"
      :confirm-label="pendingConfirm?.confirmLabel ?? '확인'"
      :danger="true"
      :loading="confirming"
      @confirm="handleConfirmAction"
      @cancel="!confirming && (pendingConfirm = null)"
    />
  </section>
</template>
