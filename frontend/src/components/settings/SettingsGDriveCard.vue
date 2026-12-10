<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { AxiosError } from 'axios'
import {
  disconnectGDrive,
  getGDriveAuthUrl,
  getGDriveConfig,
  getGDriveFolders,
  saveGDriveConfig,
  selectGDriveFolder,
  testGDriveConnection,
} from '@/api/admin'
import type { GDriveConfigResponse, GDriveFolder, GDriveStatusResponse } from '@/types/models'
import { useModalFocusTrap } from '@/composables/useModalFocusTrap'

const props = defineProps<{
  gdrive: GDriveStatusResponse | null
}>()

const emit = defineEmits<{
  updated: []
}>()

interface InlineFeedback {
  type: 'success' | 'error'
  message: string
}

const defaultRedirectUri =
  typeof window !== 'undefined'
    ? `${window.location.origin}/api/admin/gdrive/callback`
    : '/api/admin/gdrive/callback'

const config = ref<GDriveConfigResponse | null>(null)
const clientId = ref('')
const clientSecret = ref('')
const redirectUri = ref(defaultRedirectUri)
const copiedUri = ref(false)

const savingConfig = ref(false)
const configFeedback = ref<InlineFeedback | null>(null)

const connecting = ref(false)
const disconnecting = ref(false)
const showDisconnectModal = ref(false)
const disconnectModalRef = ref<HTMLElement | null>(null)
const testing = ref(false)

useModalFocusTrap({
  containerRef: disconnectModalRef,
  isOpen: showDisconnectModal,
  onEscape: () => {
    if (!disconnecting.value) {
      showDisconnectModal.value = false
    }
  },
})
const testFeedback = ref<InlineFeedback | null>(null)

const folders = ref<GDriveFolder[]>([])
const loadingFolders = ref(false)
const selectedFolderId = ref('')
const newFolderName = ref('')
const savingFolder = ref(false)
const folderFeedback = ref<InlineFeedback | null>(null)

const usagePercent = computed(() => {
  if (!props.gdrive || props.gdrive.totalBytes <= 0) return 0
  return Math.min(100, Math.round((props.gdrive.usedBytes / props.gdrive.totalBytes) * 100))
})

const currentFolderName = computed(
  () => props.gdrive?.rootFolderName || config.value?.rootFolderName || null,
)
const currentFolderId = computed(
  () => props.gdrive?.rootFolderId || config.value?.rootFolderId || null,
)

const secretPlaceholder = computed(() => {
  if (config.value?.hasClientSecret) {
    return config.value.clientSecretMasked || '•••••••• (저장됨 — 변경 시에만 입력)'
  }
  return 'GOCSPX-...'
})

function formatGb(bytes: number | undefined): string {
  if (!bytes || bytes <= 0) return '0.0 GB'
  return `${(bytes / (1024 * 1024 * 1024)).toFixed(1)} GB`
}

function extractErrorMessage(err: unknown, fallback: string): string {
  if (err instanceof AxiosError) {
    const data = err.response?.data as { message?: string; error?: string } | undefined
    return data?.message || data?.error || err.message || fallback
  }
  if (err instanceof Error && err.message) return err.message
  return fallback
}

function isPrivateOrLocalUri(uri: string): boolean {
  return /^https?:\/\/(localhost|127\.0\.0\.1|192\.168\.|10\.|172\.(1[6-9]|2\d|3[01])\.)/i.test(uri)
}

async function loadConfig(): Promise<void> {
  try {
    const data = await getGDriveConfig()
    config.value = data
    clientId.value = data.clientId ?? ''
    if (data.redirectUri) {
      // 인증키 미저장 상태이거나 서버 기본값이 내부 IP인데 외부 도메인으로 접속한 경우 현재 도메인을 우선 제안
      if (!data.clientId && isPrivateOrLocalUri(data.redirectUri) && !isPrivateOrLocalUri(defaultRedirectUri)) {
        redirectUri.value = defaultRedirectUri
      } else {
        redirectUri.value = data.redirectUri
      }
    } else {
      redirectUri.value = defaultRedirectUri
    }
    if (data.rootFolderId && !selectedFolderId.value) {
      selectedFolderId.value = data.rootFolderId
    }
  } catch {
    // 백엔드 미설정/초기 상태일 수 있으므로 조용히 무시
  }
}

function handleUseCurrentOriginUri(): void {
  redirectUri.value = defaultRedirectUri
}

async function handleCopyRedirectUri(): Promise<void> {
  try {
    await navigator.clipboard.writeText(redirectUri.value)
    copiedUri.value = true
    setTimeout(() => {
      copiedUri.value = false
    }, 2000)
  } catch {
    configFeedback.value = { type: 'error', message: '클립보드 복사에 실패했습니다.' }
  }
}

async function handleSaveConfig(): Promise<void> {
  if (!clientId.value.trim()) {
    configFeedback.value = { type: 'error', message: 'Client ID를 입력해 주세요.' }
    return
  }
  savingConfig.value = true
  configFeedback.value = null
  try {
    const saved = await saveGDriveConfig({
      clientId: clientId.value.trim(),
      clientSecret: clientSecret.value.trim() || undefined,
      redirectUri: redirectUri.value,
    })
    config.value = saved
    clientSecret.value = ''
    configFeedback.value = { type: 'success', message: 'OAuth2 인증키가 저장되었습니다.' }
    emit('updated')
  } catch (err) {
    configFeedback.value = {
      type: 'error',
      message: extractErrorMessage(err, '인증키 저장에 실패했습니다.'),
    }
  } finally {
    savingConfig.value = false
  }
}

async function handleConnectGDrive(): Promise<void> {
  connecting.value = true
  testFeedback.value = null
  try {
    const { url } = await getGDriveAuthUrl()
    window.open(url, '_blank', 'noopener,noreferrer')
  } catch (err) {
    testFeedback.value = {
      type: 'error',
      message: extractErrorMessage(
        err,
        'Google Drive OAuth 인증 URL을 생성하지 못했습니다. 인증키가 저장되었는지 확인하세요.',
      ),
    }
  } finally {
    connecting.value = false
  }
}

async function handleDisconnectGDrive(restoreToLocal: boolean): Promise<void> {
  disconnecting.value = true
  testFeedback.value = null
  try {
    const res = await disconnectGDrive(restoreToLocal)
    showDisconnectModal.value = false
    testFeedback.value = {
      type: 'success',
      message: restoreToLocal
        ? `Google Drive 파일 ${res.restoredCount}건을 로컬로 복원한 뒤 연결을 해제했습니다.`
        : 'Google Drive OAuth 연결이 해제되었습니다. (원격 파일은 Drive에 보존됨)',
    }
    emit('updated')
  } catch (err) {
    testFeedback.value = {
      type: 'error',
      message: extractErrorMessage(err, 'Google Drive 연결 해제에 실패했습니다.'),
    }
  } finally {
    disconnecting.value = false
  }
}

async function handleTestConnection(): Promise<void> {
  testing.value = true
  testFeedback.value = null
  try {
    const res = await testGDriveConnection()
    if (res.success) {
      const total = res.totalBytes ?? props.gdrive?.totalBytes ?? 0
      const used = res.usedBytes ?? props.gdrive?.usedBytes ?? 0
      const free = res.freeBytes ?? Math.max(0, total - used)
      const emailPart = res.email ? `${res.email} · ` : ''
      const quotaPart =
        total > 0
          ? `잔여 용량 ${formatGb(free)} / 전체 ${formatGb(total)}`
          : res.message || '연결이 정상적으로 확인되었습니다.'
      testFeedback.value = {
        type: 'success',
        message: `연결 테스트 성공 (${emailPart}${quotaPart})`,
      }
      emit('updated')
    } else {
      testFeedback.value = {
        type: 'error',
        message: res.error || res.message || '연결 테스트에 실패했습니다.',
      }
    }
  } catch (err) {
    testFeedback.value = {
      type: 'error',
      message: extractErrorMessage(err, 'Google Drive 연결 테스트에 실패했습니다.'),
    }
  } finally {
    testing.value = false
  }
}

async function handleLoadFolders(): Promise<void> {
  loadingFolders.value = true
  folderFeedback.value = null
  try {
    folders.value = await getGDriveFolders()
    if (folders.value.length === 0) {
      folderFeedback.value = {
        type: 'error',
        message: '조회된 폴더가 없습니다. 아래에서 새 폴더를 생성해 주세요.',
      }
    }
  } catch (err) {
    folderFeedback.value = {
      type: 'error',
      message: extractErrorMessage(err, '폴더 목록을 불러오지 못했습니다.'),
    }
  } finally {
    loadingFolders.value = false
  }
}

async function handleSelectExistingFolder(): Promise<void> {
  if (!selectedFolderId.value) return
  savingFolder.value = true
  folderFeedback.value = null
  try {
    const res = await selectGDriveFolder({ folderId: selectedFolderId.value })
    const resolvedId = res.rootFolderId || res.folderId || selectedFolderId.value
    const resolvedName =
      res.rootFolderName ||
      res.folderName ||
      folders.value.find((f) => f.id === resolvedId)?.name ||
      resolvedId
    folderFeedback.value = {
      type: 'success',
      message: `대상 폴더가 "${resolvedName}"(${resolvedId})로 지정되었습니다.`,
    }
    await loadConfig()
    emit('updated')
  } catch (err) {
    folderFeedback.value = {
      type: 'error',
      message: extractErrorMessage(err, '대상 폴더 지정에 실패했습니다.'),
    }
  } finally {
    savingFolder.value = false
  }
}

async function handleCreateAndSelectFolder(): Promise<void> {
  const name = newFolderName.value.trim()
  if (!name) return
  savingFolder.value = true
  folderFeedback.value = null
  try {
    const res = await selectGDriveFolder({ folderName: name })
    const resolvedId = res.rootFolderId || res.folderId || ''
    const resolvedName = res.rootFolderName || res.folderName || name
    newFolderName.value = ''
    selectedFolderId.value = resolvedId
    folderFeedback.value = {
      type: 'success',
      message: `새 폴더 "${resolvedName}"(${resolvedId})가 생성 및 지정되었습니다.`,
    }
    await loadConfig()
    emit('updated')
  } catch (err) {
    folderFeedback.value = {
      type: 'error',
      message: extractErrorMessage(err, '새 폴더 생성 및 지정에 실패했습니다.'),
    }
  } finally {
    savingFolder.value = false
  }
}

function feedbackStyle(type: 'success' | 'error') {
  return type === 'success'
    ? {
        backgroundColor: 'var(--success-subtle)',
        borderColor: 'var(--success-border)',
        color: 'var(--success-foreground)',
      }
    : {
        backgroundColor: 'var(--danger-subtle)',
        borderColor: 'var(--danger-border)',
        color: 'var(--danger-foreground)',
      }
}

onMounted(() => {
  void loadConfig()
})
</script>

<template>
  <div class="p-4 rounded-[var(--radius-lg)] bg-[var(--card)] border border-[var(--border)] space-y-4">
    <!-- Header & Status -->
    <div class="flex items-center justify-between gap-2">
      <div>
        <h2 class="text-[var(--text-sm)] font-semibold">Google Drive (Cold Storage)</h2>
        <p class="text-[var(--text-2xs)] text-[var(--muted-foreground)] mt-0.5">
          Tink StreamingAead (AES-256-GCM) 청크 암호화 저장 · .env 없이 웹에서 OAuth2 설정
        </p>
      </div>
      <span
        class="px-2 py-0.5 rounded-[var(--radius-sm)] text-[var(--text-2xs)] border font-medium shrink-0"
        :style="
          gdrive?.connected
            ? {
                backgroundColor: 'var(--success-subtle)',
                color: 'var(--success-foreground)',
                borderColor: 'var(--success-border)',
              }
            : {
                backgroundColor: 'var(--warning-subtle)',
                color: 'var(--warning-foreground)',
                borderColor: 'var(--warning-border)',
              }
        "
      >
        {{ gdrive?.connected ? '연결됨' : '미연결' }}
      </span>
    </div>

    <!-- Quota Summary -->
    <div class="space-y-1.5">
      <div class="flex items-baseline justify-between">
        <span class="text-[var(--text-lg)] font-bold tabular-nums">
          {{ formatGb(gdrive?.usedBytes) }}
        </span>
        <span class="text-[var(--text-2xs)] text-[var(--muted-foreground)] tabular-nums">
          / {{ formatGb(gdrive?.totalBytes) }} ({{ usagePercent }}%)
          <template v-if="gdrive?.email"> · {{ gdrive.email }}</template>
        </span>
      </div>
      <div class="h-1.5 w-full rounded-[var(--radius-full)] bg-[var(--bg-subtle)] overflow-hidden">
        <div class="h-full bg-[var(--primary)]" :style="{ width: `${usagePercent}%` }" />
      </div>
    </div>

    <!-- 1) OAuth2 Credentials Section -->
    <form class="pt-3 border-t border-[var(--card-border)] space-y-3" @submit.prevent="handleSaveConfig">
      <div class="flex flex-wrap items-center justify-between gap-2">
        <h3 class="text-[var(--text-xs)] font-semibold">1. OAuth2 인증키 설정</h3>
        <a
          href="https://console.cloud.google.com/apis/credentials"
          target="_blank"
          rel="noopener noreferrer"
          class="inline-flex items-center gap-1 px-2.5 py-1 rounded-[var(--radius-sm)] border border-[var(--border)] bg-[var(--background)] hover:bg-[var(--card-hover)] text-[var(--link)] text-[var(--text-2xs)] font-medium"
        >
          Google Cloud Console (키 발급) ↗
        </a>
      </div>

      <div class="space-y-1">
        <label for="gdrive-redirect-uri" class="block text-[var(--text-2xs)] text-[var(--muted-foreground)]">
          승인된 리디렉션 URI (Google Cloud Console에 그대로 등록)
        </label>
        <div class="flex flex-wrap gap-1.5">
          <input
            id="gdrive-redirect-uri"
            v-model="redirectUri"
            type="text"
            placeholder="https://your-domain.com/api/admin/gdrive/callback"
            class="flex-1 min-w-0 h-8 px-2.5 rounded-[var(--radius-sm)] bg-[var(--background)] border border-[var(--border)] font-mono-code text-[var(--text-2xs)] text-[var(--foreground)]"
          />
          <button
            type="button"
            class="px-2.5 h-8 rounded-[var(--radius-sm)] border border-[var(--border)] bg-[var(--background)] hover:bg-[var(--card-hover)] text-[var(--text-2xs)] shrink-0"
            @click="handleUseCurrentOriginUri"
          >
            현재 주소
          </button>
          <button
            type="button"
            class="px-2.5 h-8 rounded-[var(--radius-sm)] border border-[var(--border)] bg-[var(--background)] hover:bg-[var(--card-hover)] text-[var(--text-2xs)] shrink-0"
            @click="handleCopyRedirectUri"
          >
            {{ copiedUri ? '복사됨 ✓' : '복사' }}
          </button>
        </div>
      </div>

      <div class="grid grid-cols-1 sm:grid-cols-2 gap-2.5">
        <div class="space-y-1">
          <label for="gdrive-client-id" class="block text-[var(--text-2xs)] text-[var(--muted-foreground)]">Client ID</label>
          <input
            id="gdrive-client-id"
            v-model="clientId"
            type="text"
            placeholder="1234567890-xxx.apps.googleusercontent.com"
            class="w-full h-8 px-2.5 rounded-[var(--radius-sm)] bg-[var(--background)] border border-[var(--border)] font-mono-code text-[var(--text-2xs)]"
          />
        </div>
        <div class="space-y-1">
          <label for="gdrive-client-secret" class="block text-[var(--text-2xs)] text-[var(--muted-foreground)]">Client Secret</label>
          <input
            id="gdrive-client-secret"
            v-model="clientSecret"
            type="password"
            autocomplete="new-password"
            :placeholder="secretPlaceholder"
            class="w-full h-8 px-2.5 rounded-[var(--radius-sm)] bg-[var(--background)] border border-[var(--border)] font-mono-code text-[var(--text-2xs)]"
          />
        </div>
      </div>

      <div class="flex items-center justify-end">
        <button
          type="submit"
          :disabled="savingConfig"
          class="px-3 py-1.5 rounded-[var(--radius-sm)] border border-[var(--border)] bg-[var(--background)] hover:bg-[var(--card-hover)] font-medium disabled:opacity-50"
        >
          {{ savingConfig ? '저장 중...' : '인증키 저장' }}
        </button>
      </div>

      <div
        v-if="configFeedback"
        class="p-2 rounded-[var(--radius-sm)] border text-[var(--text-2xs)]"
        :style="feedbackStyle(configFeedback.type)"
      >
        {{ configFeedback.message }}
      </div>
    </form>

    <!-- 2) Connect & Connection Test -->
    <div class="pt-3 border-t border-[var(--card-border)] space-y-2.5">
      <div class="flex flex-wrap items-center justify-between gap-2">
        <div>
          <h3 class="text-[var(--text-xs)] font-semibold">2. 계정 연결 및 상태 확인</h3>
          <p class="text-[var(--text-2xs)] text-[var(--muted-foreground)]">
            OAuth2 drive.file 최소 권한으로 인증합니다.
          </p>
        </div>
        <div class="flex flex-wrap items-center gap-2">
          <button
            type="button"
            :disabled="testing"
            class="px-3 py-1.5 rounded-[var(--radius-sm)] border border-[var(--border)] bg-[var(--background)] hover:bg-[var(--card-hover)] font-medium disabled:opacity-50"
            @click="handleTestConnection"
          >
            {{ testing ? '테스트 중...' : '연결 테스트' }}
          </button>
          <button
            v-if="gdrive?.connected"
            type="button"
            :disabled="disconnecting"
            class="px-3 py-1.5 rounded-[var(--radius-sm)] border border-[var(--danger-border)] text-[var(--danger-foreground)] hover:bg-[var(--danger-subtle)] font-medium disabled:opacity-50"
            @click="showDisconnectModal = true"
          >
            연결 해제
          </button>
          <button
            type="button"
            :disabled="connecting"
            class="px-3 py-1.5 rounded-[var(--radius-sm)] bg-[var(--primary)] hover:bg-[var(--primary-hover)] text-[var(--primary-foreground)] font-medium disabled:opacity-50"
            @click="handleConnectGDrive"
          >
            {{ connecting ? '열기 중...' : 'Google Drive 연결하기' }}
          </button>
        </div>
      </div>

      <div
        v-if="testFeedback"
        class="p-2.5 rounded-[var(--radius-sm)] border text-[var(--text-2xs)]"
        :style="feedbackStyle(testFeedback.type)"
      >
        {{ testFeedback.message }}
      </div>
    </div>

    <!-- 3) Target Folder Selection (when connected) -->
    <div v-if="gdrive?.connected" class="pt-3 border-t border-[var(--card-border)] space-y-3">
      <div class="flex flex-wrap items-center justify-between gap-2">
        <div>
          <h3 class="text-[var(--text-xs)] font-semibold">3. 저장 / 백업 대상 폴더 지정</h3>
          <p class="text-[var(--text-2xs)] text-[var(--muted-foreground)]">
            현재 폴더:
            <span class="font-medium text-[var(--foreground)]">
              {{ currentFolderName || '미지정' }}
            </span>
            <span v-if="currentFolderId" class="font-mono-code ml-1">({{ currentFolderId }})</span>
          </p>
        </div>
        <button
          type="button"
          :disabled="loadingFolders"
          class="px-2.5 py-1 rounded-[var(--radius-sm)] border border-[var(--border)] bg-[var(--background)] hover:bg-[var(--card-hover)] text-[var(--text-2xs)] disabled:opacity-50"
          @click="handleLoadFolders"
        >
          {{ loadingFolders ? '불러오는 중...' : '폴더 목록 불러오기' }}
        </button>
      </div>

      <div v-if="folders.length > 0" class="flex gap-2">
        <select
          v-model="selectedFolderId"
          class="flex-1 h-8 px-2.5 rounded-[var(--radius-sm)] bg-[var(--background)] border border-[var(--border)] text-[var(--text-2xs)]"
        >
          <option value="" disabled>드라이브 폴더 선택...</option>
          <option v-for="folder in folders" :key="folder.id" :value="folder.id">
            {{ folder.name }} ({{ folder.id }})
          </option>
        </select>
        <button
          type="button"
          :disabled="!selectedFolderId || savingFolder"
          class="px-3 h-8 rounded-[var(--radius-sm)] bg-[var(--primary)] hover:bg-[var(--primary-hover)] text-[var(--primary-foreground)] font-medium text-[var(--text-2xs)] disabled:opacity-50 shrink-0"
          @click="handleSelectExistingFolder"
        >
          폴더 지정
        </button>
      </div>

      <div class="flex gap-2">
        <input
          v-model="newFolderName"
          type="text"
          placeholder="새 폴더 이름 입력 (예: Mungge)"
          class="flex-1 h-8 px-2.5 rounded-[var(--radius-sm)] bg-[var(--background)] border border-[var(--border)] text-[var(--text-2xs)]"
        />
        <button
          type="button"
          :disabled="!newFolderName.trim() || savingFolder"
          class="px-3 h-8 rounded-[var(--radius-sm)] border border-[var(--border)] bg-[var(--background)] hover:bg-[var(--card-hover)] font-medium text-[var(--text-2xs)] disabled:opacity-50 shrink-0"
          @click="handleCreateAndSelectFolder"
        >
          새 폴더 생성·지정
        </button>
      </div>

      <div
        v-if="folderFeedback"
        class="p-2 rounded-[var(--radius-sm)] border text-[var(--text-2xs)]"
        :style="feedbackStyle(folderFeedback.type)"
      >
        {{ folderFeedback.message }}
      </div>
    </div>

    <!-- Disconnect Choice Modal -->
    <div
      v-if="showDisconnectModal"
      class="fixed inset-0 z-[var(--z-modal)] flex items-center justify-center bg-[var(--overlay-backdrop)] p-4 text-[var(--text-xs)]"
      @click.self="!disconnecting && (showDisconnectModal = false)"
    >
      <div
        ref="disconnectModalRef"
        role="dialog"
        aria-modal="true"
        aria-label="Google Drive 연결 해제 방식 선택"
        class="w-full max-w-md rounded-[var(--radius-lg)] bg-[var(--card)] border border-[var(--border)] shadow-[var(--shadow-modal)] p-5 space-y-4"
      >
        <div class="flex items-center justify-between border-b border-[var(--card-border)] pb-3">
          <h3 class="text-[var(--text-sm)] font-semibold">Google Drive 연결 해제</h3>
          <button
            type="button"
            aria-label="닫기"
            :disabled="disconnecting"
            class="text-[var(--muted-foreground)] hover:text-[var(--foreground)]"
            @click="showDisconnectModal = false"
          >
            ✕
          </button>
        </div>

        <p class="text-[var(--muted-foreground)] leading-relaxed">
          현재 Google Drive에 연동된 챕터가
          <strong class="text-[var(--foreground)] tabular-nums">{{ gdrive?.gdriveChapterCount ?? 0 }}개</strong>
          있습니다. 연결 해제 방식을 선택해 주세요.
        </p>

        <div class="space-y-2">
          <button
            type="button"
            :disabled="disconnecting"
            class="w-full p-3 rounded-[var(--radius-md)] border border-[var(--primary-border)] bg-[var(--primary-subtle)] hover:opacity-90 text-left space-y-0.5 disabled:opacity-50"
            @click="handleDisconnectGDrive(true)"
          >
            <div class="font-semibold text-[var(--foreground)]">
              {{ disconnecting ? '로컬 복원 및 해제 진행 중...' : '1. 로컬에 복원 후 연결 해제 (권장)' }}
            </div>
            <div class="text-[var(--text-2xs)] text-[var(--muted-foreground)]">
              클라우드의 암호화 파일을 모두 로컬 폴더로 복호화 다운로드(영구 보관)한 뒤 OAuth 토큰을 삭제합니다.
            </div>
          </button>

          <button
            type="button"
            :disabled="disconnecting"
            class="w-full p-3 rounded-[var(--radius-md)] border border-[var(--danger-border)] hover:bg-[var(--danger-subtle)] text-left space-y-0.5 disabled:opacity-50"
            @click="handleDisconnectGDrive(false)"
          >
            <div class="font-semibold text-[var(--danger-foreground)]">
              2. OAuth 연결만 즉시 해제
            </div>
            <div class="text-[var(--text-2xs)] text-[var(--muted-foreground)]">
              Drive의 파일은 유지한 채 OAuth 토큰만 삭제합니다. 로컬에 없는 클라우드 전용 챕터는 재연결 전까지 열람할 수 없습니다.
            </div>
          </button>
        </div>

        <div class="flex justify-end pt-1">
          <button
            type="button"
            :disabled="disconnecting"
            class="px-3 py-1.5 rounded-[var(--radius-sm)] border border-[var(--border)]"
            @click="showDisconnectModal = false"
          >
            취소
          </button>
        </div>
      </div>
    </div>
  </div>
</template>
