<script setup lang="ts">
import { t } from '@/i18n'
import { isAxiosError } from 'axios'
import { ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import AppIcon from '@/components/AppIcon.vue'
import {
  createReadingList,
  getCoverImageUrl,
  getReadingListDetail,
  removeReadingListItem,
  reorderReadingListItems,
  updateReadingList,
} from '@/api/library'
import type { ReadingListDetail, ReadingListSummary } from '@/types/models'

const props = defineProps<{
  readingLists: ReadingListSummary[]
  loading: boolean
}>()

const emit = defineEmits<{
  'update:readingLists': [lists: ReadingListSummary[]]
  requestDelete: [list: ReadingListSummary]
  feedback: [message: string]
  error: [message: string]
  clearNotices: []
}>()

const router = useRouter()

const newReadingListName = ref('')
const newReadingListDesc = ref('')

const expandedListIds = ref<Record<number, boolean>>({})
const loadingListIds = ref<Record<number, boolean>>({})
const expandedListDetails = ref<Record<number, ReadingListDetail>>({})

const editingListId = ref<number | null>(null)
const editListName = ref('')
const editListDesc = ref('')

watch(
  () => props.readingLists,
  (lists) => {
    const validIds = new Set(lists.map((item) => item.id))
    if (editingListId.value !== null && !validIds.has(editingListId.value)) {
      cancelEditReadingList()
    }
    const nextExpanded: Record<number, boolean> = {}
    for (const key of Object.keys(expandedListIds.value)) {
      const id = Number(key)
      if (validIds.has(id) && expandedListIds.value[id]) {
        nextExpanded[id] = true
      }
    }
    expandedListIds.value = nextExpanded

    const nextDetails: Record<number, ReadingListDetail> = {}
    for (const key of Object.keys(expandedListDetails.value)) {
      const id = Number(key)
      const detail = expandedListDetails.value[id]
      if (validIds.has(id) && detail) {
        nextDetails[id] = detail
      }
    }
    expandedListDetails.value = nextDetails
  },
)

async function handleCreateReadingList(): Promise<void> {
  const name = newReadingListName.value.trim()
  const description = newReadingListDesc.value.trim()
  if (!name) return
  emit('clearNotices')
  try {
    const created = await createReadingList({
      name,
      description: description || undefined,
    })
    emit('update:readingLists', [created, ...props.readingLists])
    newReadingListName.value = ''
    newReadingListDesc.value = ''
    emit('feedback', t('readingLists.readingListWasCreated', { name: created.name }))
  } catch (err) {
    if (isAxiosError(err) && err.response?.status === 409) {
      emit('error', t('readingLists.aReadingListWithThatNameAlreadyExists'))
    } else {
      emit('error', t('series.couldNotCreateTheReadingList'))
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
  emit('clearNotices')
  try {
    const updated = await updateReadingList(listId, {
      name,
      description: description || undefined,
    })
    emit(
      'update:readingLists',
      props.readingLists.map((item) => (item.id === listId ? updated : item)),
    )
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
    emit('feedback', t('readingLists.readingListWasUpdated', { name: updated.name }))
  } catch (err) {
    if (isAxiosError(err) && err.response?.status === 409) {
      emit('error', t('readingLists.aReadingListWithThatNameAlreadyExists'))
    } else {
      emit('error', t('readingLists.couldNotUpdateTheReadingList'))
    }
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
    emit('error', t('readingLists.couldNotLoadTheReadingListItems'))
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
  emit('clearNotices')
  const detail = await fetchReadingListDetailCached(list.id)
  if (!detail) return
  const resumeId = detail.resumeChapterId ?? detail.items[0]?.chapter.id
  if (!resumeId) {
    emit('error', t('readingLists.thereAreNoMoreChaptersToRead'))
    return
  }
  void router.push({
    path: `/reader/${resumeId}`,
    query: { readingListId: String(list.id) },
  })
}

function syncReadingListSummary(detail: ReadingListDetail): void {
  emit(
    'update:readingLists',
    props.readingLists.map((summary) =>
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
    ),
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
  emit('clearNotices')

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
    emit('error', t('readingLists.couldNotReorderReadingListItems'))
  }
}

async function handleRemoveReadingListItem(listId: number, chapterId: number): Promise<void> {
  emit('clearNotices')
  try {
    const updated = await removeReadingListItem(listId, chapterId)
    expandedListDetails.value = { ...expandedListDetails.value, [listId]: updated }
    syncReadingListSummary(updated)
  } catch {
    emit('error', t('readingLists.couldNotRemoveTheItemFromTheReading'))
  }
}

function openReadingListChapter(listId: number, chapterId: number): void {
  void router.push({
    path: `/reader/${chapterId}`,
    query: { readingListId: String(listId) },
  })
}
</script>

<template>
  <div class="space-y-5">
    <form
      class="flex flex-wrap items-center gap-2 max-w-2xl"
      @submit.prevent="handleCreateReadingList"
    >
      <input
        v-model="newReadingListName"
        type="text"
        :aria-label="t('readingLists.newReadingListName')"
        :placeholder="t('readingLists.newReadingListNameEllipsis')"
        class="flex-1 min-w-[180px] h-9 sm:h-8 px-2.5 rounded-[var(--radius-sm)] bg-[var(--card)] border border-[var(--border)] text-[var(--foreground)] placeholder-[var(--placeholder)]"
      />
      <input
        v-model="newReadingListDesc"
        type="text"
        :aria-label="t('readingLists.newReadingListDescription')"
        :placeholder="t('readingLists.descriptionOptional')"
        class="flex-1 min-w-[180px] h-9 sm:h-8 px-2.5 rounded-[var(--radius-sm)] bg-[var(--card)] border border-[var(--border)] text-[var(--foreground)] placeholder-[var(--placeholder)]"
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
              {{ t('readingLists.chapterProgress', { completedCount: list.completedCount, itemCount: list.itemCount }) }}
            </div>
          </div>
        </div>

        <div class="flex flex-wrap items-center gap-1.5 shrink-0">
          <button
            type="button"
            :disabled="list.itemCount === 0"
            class="w-9 h-9 sm:w-7 sm:h-7 rounded-[var(--radius-sm)] bg-[var(--primary)] hover:bg-[var(--primary-hover)] text-[var(--primary-foreground)] inline-flex items-center justify-center disabled:opacity-40 disabled:cursor-not-allowed"
            :title="t('readingLists.continueReading')"
            :aria-label="t('readingLists.continueReading')"
            @click="handleContinueReadingList(list)"
          >
            <AppIcon name="play" :size="13" />
          </button>
          <button
            type="button"
            class="w-9 h-9 sm:w-7 sm:h-7 rounded-[var(--radius-sm)] border border-[var(--border)] bg-[var(--background)] hover:bg-[var(--card-hover)] text-[var(--muted-foreground)] hover:text-[var(--foreground)] inline-flex items-center justify-center"
            :title="expandedListIds[list.id] ? t('readingLists.collapse') : t('readingLists.viewItems')"
            :aria-label="expandedListIds[list.id] ? t('readingLists.collapse') : t('readingLists.viewItems')"
            @click="toggleReadingListExpand(list.id)"
          >
            <AppIcon :name="expandedListIds[list.id] ? 'chevron-up' : 'chevron-down'" :size="14" />
          </button>
          <button
            type="button"
            class="w-9 h-9 sm:w-7 sm:h-7 rounded-[var(--radius-sm)] border border-[var(--border)] bg-[var(--background)] hover:bg-[var(--card-hover)] text-[var(--muted-foreground)] hover:text-[var(--foreground)] inline-flex items-center justify-center"
            :title="editingListId === list.id ? t('common.cancel') : t('common.edit')"
            :aria-label="editingListId === list.id ? t('common.cancel') : t('common.edit')"
            @click="
              editingListId === list.id ? cancelEditReadingList() : startEditReadingList(list)
            "
          >
            <AppIcon :name="editingListId === list.id ? 'close' : 'edit'" :size="14" />
          </button>
          <button
            type="button"
            class="w-9 h-9 sm:w-7 sm:h-7 rounded-[var(--radius-sm)] border border-[var(--danger-border)] text-[var(--danger-foreground)] hover:bg-[var(--danger-subtle)] inline-flex items-center justify-center"
            :title="t('common.delete')"
            :aria-label="t('common.delete')"
            @click="emit('requestDelete', list)"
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
          :aria-label="t('readingLists.readingListName')"
          :placeholder="t('readingLists.readingListNameEllipsis')"
          class="flex-1 min-w-[160px] h-9 sm:h-8 px-2.5 rounded-[var(--radius-sm)] bg-[var(--background)] border border-[var(--border)] text-[var(--foreground)]"
        />
        <input
          v-model="editListDesc"
          type="text"
          :aria-label="t('readingLists.readingListDescription')"
          :placeholder="t('readingLists.descriptionOptional')"
          class="flex-1 min-w-[160px] h-9 sm:h-8 px-2.5 rounded-[var(--radius-sm)] bg-[var(--background)] border border-[var(--border)] text-[var(--foreground)]"
        />
        <button
          type="submit"
          class="h-8 px-3 rounded-[var(--radius-sm)] bg-[var(--primary)] hover:bg-[var(--primary-hover)] text-[var(--primary-foreground)] font-medium"
        >
          {{ t('common.save') }}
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
          {{ t('readingLists.loadingItems') }}
        </div>
        <div
          v-else-if="
            expandedListDetails[list.id] && expandedListDetails[list.id]!.items.length === 0
          "
          class="py-3 text-[var(--muted-foreground)]"
        >
          {{ t('readingLists.noChaptersAddedYet') }}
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
                {{ t('readingLists.finished') }}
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
                class="w-9 h-9 sm:w-7 sm:h-7 rounded-[var(--radius-sm)] border border-[var(--border)] bg-[var(--background)] hover:bg-[var(--card-hover)] inline-flex items-center justify-center disabled:opacity-40 disabled:cursor-not-allowed"
                :title="t('readingLists.moveUp')"
                :aria-label="t('readingLists.moveUp')"
                @click="handleMoveReadingListItem(list.id, idx, -1)"
              >
                <AppIcon name="chevron-up" :size="14" />
              </button>
              <button
                type="button"
                :disabled="idx === expandedListDetails[list.id]!.items.length - 1"
                class="w-9 h-9 sm:w-7 sm:h-7 rounded-[var(--radius-sm)] border border-[var(--border)] bg-[var(--background)] hover:bg-[var(--card-hover)] inline-flex items-center justify-center disabled:opacity-40 disabled:cursor-not-allowed"
                :title="t('readingLists.moveDown')"
                :aria-label="t('readingLists.moveDown')"
                @click="handleMoveReadingListItem(list.id, idx, 1)"
              >
                <AppIcon name="chevron-down" :size="14" />
              </button>
              <button
                type="button"
                class="w-9 h-9 sm:w-7 sm:h-7 rounded-[var(--radius-sm)] border border-[var(--danger-border)] text-[var(--danger-foreground)] hover:bg-[var(--danger-subtle)] inline-flex items-center justify-center"
                :title="t('common.remove')"
                :aria-label="t('common.remove')"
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
      {{ t('readingLists.noReadingListsYet') }}
    </div>
  </div>
</template>
