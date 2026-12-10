<script setup lang="ts">
import { computed } from 'vue'
import { useRouter } from 'vue-router'
import AppIcon from '@/components/AppIcon.vue'
import { reorderSmartFilters, updateSmartFilter } from '@/api/library'
import { useLibraryStore } from '@/stores/library'
import type { AgeRating, PublicationStatus, SmartFilterCriteria, SmartFilterItem } from '@/types/models'

defineProps<{
  loading: boolean
}>()

const emit = defineEmits<{
  requestDelete: [filter: SmartFilterItem]
  feedback: [message: string]
  error: [message: string]
  clearNotices: []
}>()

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

const router = useRouter()
const libraryStore = useLibraryStore()

const smartFilters = computed(() => libraryStore.smartFilters)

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
  emit('clearNotices')
  try {
    const nextPinned = !filter.pinned
    await updateSmartFilter(filter.id, { pinned: nextPinned })
    await libraryStore.fetchSmartFilters()
    emit(
      'feedback',
      nextPinned
        ? `"${filter.name}" 필터를 대시보드 선반에 고정했습니다.`
        : `"${filter.name}" 필터의 대시보드 고정을 해제했습니다.`,
    )
  } catch {
    emit('error', '스마트 필터 고정 상태 변경에 실패했습니다.')
  }
}

async function handleMoveSmartFilter(index: number, direction: -1 | 1): Promise<void> {
  const list = libraryStore.smartFilters
  const targetIndex = index + direction
  if (targetIndex < 0 || targetIndex >= list.length) return
  emit('clearNotices')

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
    emit('error', '스마트 필터 순서 변경에 실패했습니다.')
  }
}

function openSmartFilterInLibrary(filterId: number): void {
  void router.push({ path: '/library', query: { smartFilterId: String(filterId) } })
}
</script>

<template>
  <div class="space-y-4">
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
            class="w-9 h-9 sm:w-7 sm:h-7 rounded-[var(--radius-sm)] border inline-flex items-center justify-center transition-colors"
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
            class="w-9 h-9 sm:w-7 sm:h-7 rounded-[var(--radius-sm)] border border-[var(--border)] bg-[var(--background)] hover:bg-[var(--card-hover)] inline-flex items-center justify-center disabled:opacity-40 disabled:cursor-not-allowed"
            title="위로"
            aria-label="위로"
            @click="handleMoveSmartFilter(idx, -1)"
          >
            <AppIcon name="chevron-up" :size="14" />
          </button>
          <button
            type="button"
            :disabled="idx === smartFilters.length - 1"
            class="w-9 h-9 sm:w-7 sm:h-7 rounded-[var(--radius-sm)] border border-[var(--border)] bg-[var(--background)] hover:bg-[var(--card-hover)] inline-flex items-center justify-center disabled:opacity-40 disabled:cursor-not-allowed"
            title="아래로"
            aria-label="아래로"
            @click="handleMoveSmartFilter(idx, 1)"
          >
            <AppIcon name="chevron-down" :size="14" />
          </button>
          <button
            type="button"
            class="w-9 h-9 sm:w-7 sm:h-7 rounded-[var(--radius-sm)] bg-[var(--primary)] hover:bg-[var(--primary-hover)] text-[var(--primary-foreground)] inline-flex items-center justify-center"
            title="서재에서 열기"
            aria-label="서재에서 열기"
            @click="openSmartFilterInLibrary(filter.id)"
          >
            <AppIcon name="external-link" :size="14" />
          </button>
          <button
            type="button"
            class="w-9 h-9 sm:w-7 sm:h-7 rounded-[var(--radius-sm)] border border-[var(--danger-border)] text-[var(--danger-foreground)] hover:bg-[var(--danger-subtle)] inline-flex items-center justify-center"
            title="삭제"
            aria-label="삭제"
            @click="emit('requestDelete', filter)"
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
</template>
