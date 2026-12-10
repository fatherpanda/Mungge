<script setup lang="ts">
import { ref } from 'vue'
import { regenerateOpdsApiKey } from '@/api/admin'
import { useAuthStore } from '@/stores/auth'
import AppIcon from '@/components/AppIcon.vue'

const authStore = useAuthStore()

const libraryViewDraft = ref(authStore.defaultLibraryView)
const savingLibraryView = ref(false)
const libraryViewFeedback = ref<{ message: string; failed: boolean } | null>(null)

const opdsUrl = ref(`${window.location.origin}/opds/v1.2/catalog`)
const newlyIssuedKey = ref<string | null>(null)
const copying = ref(false)
const regenerating = ref(false)
const notice = ref<string | null>(null)

async function saveLibraryView(): Promise<void> {
  if (savingLibraryView.value || libraryViewDraft.value === authStore.defaultLibraryView) return
  savingLibraryView.value = true
  libraryViewFeedback.value = null
  try {
    await authStore.updateDefaultLibraryView(libraryViewDraft.value)
    libraryViewFeedback.value = { message: '서재 기본 보기를 저장했습니다.', failed: false }
  } catch {
    libraryViewFeedback.value = { message: '서재 기본 보기를 저장하지 못했습니다.', failed: true }
  } finally {
    savingLibraryView.value = false
  }
}

async function handleCopyUrl(): Promise<void> {
  try {
    await navigator.clipboard.writeText(opdsUrl.value)
    copying.value = true
    setTimeout(() => {
      copying.value = false
    }, 1800)
  } catch {
    notice.value = '클립보드 복사에 실패했습니다.'
  }
}

async function handleRegenerateKey(): Promise<void> {
  regenerating.value = true
  notice.value = null
  try {
    const res = await regenerateOpdsApiKey()
    newlyIssuedKey.value = res.apiKey
    if (res.opdsUrl) {
      opdsUrl.value = res.opdsUrl
    }
  } catch {
    notice.value = 'OPDS API 키 재발급에 실패했습니다.'
  } finally {
    regenerating.value = false
  }
}
</script>

<template>
  <div class="space-y-5 text-[var(--text-xs)]">
    <!-- Account Summary -->
    <div class="p-4 rounded-[var(--radius-lg)] bg-[var(--card)] border border-[var(--border)] space-y-3">
      <h2 class="text-[var(--text-sm)] font-semibold">계정 및 기본 읽기 설정</h2>
      <div class="grid grid-cols-1 sm:grid-cols-3 gap-3">
        <div class="p-3 rounded-[var(--radius-md)] bg-[var(--background)] border border-[var(--card-border)]">
          <div class="text-[var(--text-2xs)] text-[var(--muted-foreground)]">아이디</div>
          <div class="mt-1 font-semibold">{{ authStore.user?.username ?? '-' }}</div>
        </div>
        <div class="p-3 rounded-[var(--radius-md)] bg-[var(--background)] border border-[var(--card-border)]">
          <div class="text-[var(--text-2xs)] text-[var(--muted-foreground)]">역할</div>
          <div class="mt-1 font-semibold">{{ authStore.user?.role ?? '-' }}</div>
        </div>
        <div class="p-3 rounded-[var(--radius-md)] bg-[var(--background)] border border-[var(--card-border)]">
          <div class="text-[var(--text-2xs)] text-[var(--muted-foreground)]">허용 연령 등급</div>
          <div class="mt-1 font-semibold">{{ authStore.user?.maxAgeRating ?? '-' }}</div>
        </div>
      </div>

      <form class="border-t border-[var(--border)] pt-3 space-y-2" @submit.prevent="saveLibraryView">
        <label for="default-library-view" class="block font-semibold">서재 기본 보기</label>
        <p id="default-library-view-help" class="text-[var(--muted-foreground)]">
          새 브라우저에서 적용됩니다. 브라우저에서 보기를 고르면 그 선택이 우선합니다.
        </p>
        <div class="flex flex-wrap items-center gap-2">
          <select
            id="default-library-view"
            v-model="libraryViewDraft"
            aria-describedby="default-library-view-help"
            :disabled="savingLibraryView"
            class="h-8 px-2.5 rounded-[var(--radius-sm)] bg-[var(--background)] border border-[var(--border)]"
            @change="libraryViewFeedback = null"
          >
            <option value="grid">그리드 보기</option>
            <option value="list">리스트 보기</option>
          </select>
          <button
            type="submit"
            :disabled="savingLibraryView || libraryViewDraft === authStore.defaultLibraryView"
            class="h-8 px-3 rounded-[var(--radius-sm)] bg-[var(--primary)] hover:bg-[var(--primary-hover)] text-[var(--primary-foreground)] font-semibold disabled:opacity-50"
          >
            {{ savingLibraryView ? '저장 중…' : '저장' }}
          </button>
        </div>
        <p
          v-if="libraryViewFeedback"
          :role="libraryViewFeedback.failed ? 'alert' : 'status'"
          :class="libraryViewFeedback.failed ? 'text-[var(--danger-foreground)]' : 'text-[var(--muted-foreground)]'"
        >
          {{ libraryViewFeedback.message }}
        </p>
      </form>
    </div>

    <!-- OPDS Integration -->
    <div class="p-4 rounded-[var(--radius-lg)] bg-[var(--card)] border border-[var(--border)] space-y-3">
      <div class="flex flex-wrap items-center justify-between gap-2">
        <h2 class="text-[var(--text-sm)] font-semibold">OPDS 1.2 외부 앱 연동</h2>
        <button
          type="button"
          :disabled="regenerating"
          class="w-8 h-8 rounded-[var(--radius-sm)] border border-[var(--border)] bg-[var(--background)] hover:bg-[var(--card-hover)] inline-flex items-center justify-center disabled:opacity-50"
          :title="regenerating ? '발급 중...' : 'API 키 재발급'"
          aria-label="API 키 재발급"
          @click="handleRegenerateKey"
        >
          <AppIcon name="refresh" :size="15" />
        </button>
      </div>

      <div class="flex items-center gap-2">
        <code
          class="flex-1 px-3 py-2 rounded-[var(--radius-sm)] bg-[var(--background)] border border-[var(--border)] font-mono-code text-[var(--text-2xs)] truncate"
        >
          {{ opdsUrl }}
        </code>
        <button
          type="button"
          class="w-8 h-8 rounded-[var(--radius-sm)] bg-[var(--primary)] hover:bg-[var(--primary-hover)] text-[var(--primary-foreground)] inline-flex items-center justify-center shrink-0"
          :title="copying ? '복사됨' : 'URL 복사'"
          :aria-label="copying ? '복사됨' : 'URL 복사'"
          @click="handleCopyUrl"
        >
          <AppIcon :name="copying ? 'check' : 'copy'" :size="15" />
        </button>
      </div>

      <div
        v-if="newlyIssuedKey"
        class="p-3 rounded-[var(--radius-md)] border space-y-1.5"
        style="
          background-color: var(--warning-subtle);
          border-color: var(--warning-border);
          color: var(--warning-foreground);
        "
      >
        <div class="font-semibold">새 OPDS API 키가 발급되었습니다 (이 화면을 벗어나면 다시 표시되지 않습니다)</div>
        <code class="block font-mono-code text-[var(--text-2xs)] break-all text-[var(--foreground)]">
          {{ newlyIssuedKey }}
        </code>
      </div>

      <p v-if="notice" class="text-[var(--danger-foreground)]">{{ notice }}</p>
    </div>
  </div>
</template>
