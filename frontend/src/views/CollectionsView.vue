<script setup lang="ts">
import { t } from '@/i18n'
import { isAxiosError } from 'axios'
import { computed, onMounted, ref, useId, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import SeriesCard from '@/components/SeriesCard.vue'
import AppIcon from '@/components/AppIcon.vue'
import ConfirmModal from '@/components/ConfirmModal.vue'
import ReadingListsTab from '@/components/collections/ReadingListsTab.vue'
import SmartFiltersTab from '@/components/collections/SmartFiltersTab.vue'
import WantToReadTab from '@/components/collections/WantToReadTab.vue'
import BookmarksTab from '@/components/collections/BookmarksTab.vue'
import { useModalFocusTrap } from '@/composables/useModalFocusTrap'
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
  updateCollection,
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

const editingCollection = ref<CollectionItem | null>(null)
const editCollectionName = ref('')
const editCollectionDesc = ref('')
const savingCollectionEdit = ref(false)
const editCollectionError = ref<string | null>(null)
const editCollectionDialogRef = ref<HTMLElement | null>(null)
const editCollectionTitleId = useId()

function openEditCollectionModal(col: CollectionItem): void {
  editingCollection.value = col
  editCollectionName.value = col.name
  editCollectionDesc.value = col.description ?? ''
  editCollectionError.value = null
}

function closeEditCollectionModal(): void {
  if (savingCollectionEdit.value) return
  editingCollection.value = null
  editCollectionError.value = null
}

useModalFocusTrap({
  containerRef: editCollectionDialogRef,
  isOpen: () => editingCollection.value !== null,
  onEscape: closeEditCollectionModal,
})

async function handleUpdateCollection(): Promise<void> {
  const target = editingCollection.value
  const name = editCollectionName.value.trim()
  if (!target || !name || savingCollectionEdit.value) return
  savingCollectionEdit.value = true
  editCollectionError.value = null
  clearNotices()
  try {
    const description = editCollectionDesc.value.trim()
    const updated = await updateCollection(target.id, {
      name,
      description: description || undefined,
    })
    collections.value = collections.value.map((c) =>
      c.id === target.id ? { ...c, ...updated, series: updated.series ?? c.series } : c,
    )
    editingCollection.value = null
    feedback.value = t('collections.collectionWasUpdated', { name: updated.name ?? name })
  } catch (err) {
    if (isAxiosError(err) && err.response?.status === 409) {
      editCollectionError.value = t('collections.aCollectionWithThatNameAlreadyExists')
    } else {
      editCollectionError.value = extractApiErrorMessage(err, t('collections.couldNotUpdateTheCollection'))
    }
  } finally {
    savingCollectionEdit.value = false
  }
}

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
    errorFeedback.value = extractApiErrorMessage(err, t('collections.couldNotLoadCollectionsAndReadingLists'))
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
    feedback.value = t('collections.collectionWasCreated', { name: created.name })
  } catch (err) {
    if (isAxiosError(err) && err.response?.status === 409) {
      errorFeedback.value = t('collections.aCollectionWithThatNameAlreadyExists')
    } else {
      errorFeedback.value = t('collections.couldNotCreateTheCollection')
    }
  }
}

function requestDeleteCollection(col: CollectionItem): void {
  pendingConfirm.value = {
    title: t('collections.deleteCollection'),
    message: t('collections.deleteTheCollection', { name: col.name }),
    confirmLabel: t('common.delete'),
    onConfirm: async () => {
      clearNotices()
      try {
        await deleteCollection(col.id)
        collections.value = collections.value.filter((c) => c.id !== col.id)
        feedback.value = t('collections.collectionWasDeleted', { name: col.name })
      } catch {
        errorFeedback.value = t('collections.couldNotDeleteTheCollection')
      }
    },
  }
}

function requestDeleteReadingList(list: ReadingListSummary): void {
  pendingConfirm.value = {
    title: t('collections.deleteReadingList'),
    message: t('collections.deleteTheReadingList', { name: list.name }),
    confirmLabel: t('common.delete'),
    onConfirm: async () => {
      clearNotices()
      try {
        await deleteReadingList(list.id)
        readingLists.value = readingLists.value.filter((item) => item.id !== list.id)
        feedback.value = t('collections.readingListWasDeleted', { name: list.name })
      } catch {
        errorFeedback.value = t('collections.couldNotDeleteTheReadingList')
      }
    },
  }
}

function requestDeleteSmartFilter(filter: SmartFilterItem): void {
  pendingConfirm.value = {
    title: t('collections.deleteSmartFilter'),
    message: t('collections.deleteTheSmartFilter', { name: filter.name }),
    confirmLabel: t('common.delete'),
    onConfirm: async () => {
      clearNotices()
      try {
        await deleteSmartFilter(filter.id)
        await libraryStore.fetchSmartFilters()
        feedback.value = t('collections.smartFilterWasDeleted', { name: filter.name })
      } catch {
        errorFeedback.value = t('collections.couldNotDeleteTheSmartFilter')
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
    errorFeedback.value = t('collections.couldNotDeleteTheBookmark')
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
      <h1 class="text-[var(--text-base)] font-semibold">{{ t('collections.collectionsAndReadingLists') }}</h1>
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
        {{ t('collections.collectionsCount', { count: collections.length }) }}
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
        {{ t('collections.readingListsCount', { count: readingLists.length }) }}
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
        {{ t('collections.smartFiltersCount', { count: smartFilters.length }) }}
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
        {{ t('collections.wantToReadCount', { count: wantToReadList.length }) }}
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
        {{ t('collections.bookmarksCount', { count: bookmarks.length }) }}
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
        :title="t('common.close')"
        :aria-label="t('common.close')"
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
        :title="t('common.close')"
        :aria-label="t('common.close')"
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
          :aria-label="t('collections.newCollectionName')"
          :placeholder="t('collections.newCollectionNameEllipsis')"
          class="flex-1 h-9 sm:h-8 px-2.5 rounded-[var(--radius-sm)] bg-[var(--card)] border border-[var(--border)] text-[var(--foreground)] placeholder-[var(--placeholder)]"
        />
        <button
          type="submit"
          class="w-9 h-9 sm:w-8 sm:h-8 rounded-[var(--radius-sm)] bg-[var(--primary)] hover:bg-[var(--primary-hover)] text-[var(--primary-foreground)] inline-flex items-center justify-center shrink-0"
          :title="t('common.create')"
          :aria-label="t('common.create')"
        >
          <AppIcon name="plus" :size="15" />
        </button>
      </form>

      <div
        v-for="col in collections"
        :key="col.id"
        class="p-4 rounded-[var(--radius-lg)] bg-[var(--card)] border border-[var(--border)] space-y-3"
      >
        <div class="flex items-start justify-between gap-2">
          <div class="min-w-0">
            <div class="font-semibold text-[var(--text-sm)]">
              {{ col.name }}
              <span class="ml-1.5 text-[var(--text-2xs)] font-normal text-[var(--muted-foreground)] tabular-nums">
                {{ t('collections.seriesCount', { seriesCount: col.seriesCount }, col.seriesCount) }}
              </span>
            </div>
            <p v-if="col.description" class="text-[var(--text-2xs)] text-[var(--muted-foreground)] mt-0.5 break-words">
              {{ col.description }}
            </p>
          </div>
          <div class="flex items-center gap-1.5 shrink-0">
            <button
              type="button"
              class="w-9 h-9 sm:w-7 sm:h-7 rounded-[var(--radius-sm)] border border-[var(--border)] text-[var(--muted-foreground)] hover:text-[var(--foreground)] hover:bg-[var(--card-hover)] inline-flex items-center justify-center"
              :title="t('collections.editCollection')"
              :aria-label="t('collections.editCollection')"
              @click="openEditCollectionModal(col)"
            >
              <AppIcon name="edit" :size="14" />
            </button>
            <button
              type="button"
              class="w-9 h-9 sm:w-7 sm:h-7 rounded-[var(--radius-sm)] border border-[var(--danger-border)] text-[var(--danger-foreground)] hover:bg-[var(--danger-subtle)] inline-flex items-center justify-center"
              :title="t('collections.deleteCollection')"
              :aria-label="t('collections.deleteCollection')"
              @click="requestDeleteCollection(col)"
            >
              <AppIcon name="trash" :size="14" />
            </button>
          </div>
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
          {{ t('collections.noTitlesAddedYet') }}
        </div>
      </div>

      <div
        v-if="!loading && collections.length === 0"
        class="p-8 text-center rounded-[var(--radius-lg)] bg-[var(--card)] border border-[var(--border)] text-[var(--muted-foreground)]"
      >
        {{ t('collections.noCollectionsYet') }}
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
      :confirm-label="pendingConfirm?.confirmLabel ?? t('common.confirm')"
      :danger="true"
      :loading="confirming"
      @confirm="handleConfirmAction"
      @cancel="!confirming && (pendingConfirm = null)"
    />

    <Teleport to="body">
      <div
        v-if="editingCollection"
        class="fixed inset-0 z-[var(--z-modal)] flex items-center justify-center p-4 text-[var(--text-xs)]"
      >
        <div
          class="absolute inset-0 bg-[var(--overlay-backdrop)]"
          aria-hidden="true"
          @click="closeEditCollectionModal"
        />
        <div
          ref="editCollectionDialogRef"
          role="dialog"
          aria-modal="true"
          :aria-labelledby="editCollectionTitleId"
          class="relative w-full max-w-md rounded-[var(--radius-lg)] bg-[var(--card)] border border-[var(--border)] shadow-[var(--shadow-modal)] p-5 space-y-4 text-[var(--foreground)]"
        >
          <div class="flex items-center justify-between border-b border-[var(--card-border)] pb-3">
            <h3 :id="editCollectionTitleId" class="text-[var(--text-sm)] font-semibold">
              {{ t('collections.editCollection') }}
            </h3>
            <button
              type="button"
              :disabled="savingCollectionEdit"
              :aria-label="t('common.close')"
              class="text-[var(--muted-foreground)] hover:text-[var(--foreground)] disabled:opacity-50"
              @click="closeEditCollectionModal"
            >
              ✕
            </button>
          </div>

          <form class="space-y-3" @submit.prevent="handleUpdateCollection">
            <div class="space-y-1">
              <label for="collection-edit-name" class="block text-[var(--muted-foreground)]">
                {{ t('collections.collectionName') }}
              </label>
              <input
                id="collection-edit-name"
                v-model="editCollectionName"
                type="text"
                required
                class="w-full h-8 px-2.5 rounded-[var(--radius-sm)] bg-[var(--background)] border border-[var(--border)]"
              />
            </div>

            <div class="space-y-1">
              <label for="collection-edit-desc" class="block text-[var(--muted-foreground)]">
                {{ t('collections.collectionDescription') }}
              </label>
              <textarea
                id="collection-edit-desc"
                v-model="editCollectionDesc"
                rows="3"
                :placeholder="t('collections.descriptionOptional')"
                class="w-full p-2.5 rounded-[var(--radius-sm)] bg-[var(--background)] border border-[var(--border)]"
              />
            </div>

            <p v-if="editCollectionError" class="text-[var(--text-2xs)] text-[var(--danger-foreground)]">
              {{ editCollectionError }}
            </p>

            <div class="flex justify-end gap-2 pt-2 border-t border-[var(--card-border)]">
              <button
                type="button"
                :disabled="savingCollectionEdit"
                class="px-3 py-1.5 rounded-[var(--radius-sm)] border border-[var(--border)] hover:bg-[var(--background)] disabled:opacity-50"
                @click="closeEditCollectionModal"
              >
                {{ t('common.cancel') }}
              </button>
              <button
                type="submit"
                :disabled="savingCollectionEdit || !editCollectionName.trim()"
                class="px-4 py-1.5 rounded-[var(--radius-sm)] bg-[var(--primary)] hover:bg-[var(--primary-hover)] text-[var(--primary-foreground)] font-semibold disabled:opacity-50"
              >
                {{ savingCollectionEdit ? t('common.saving') : t('common.save') }}
              </button>
            </div>
          </form>
        </div>
      </div>
    </Teleport>
  </section>
</template>
