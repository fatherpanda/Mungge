<script setup lang="ts">
import { t } from '@/i18n'
import { computed, onMounted, ref } from 'vue'
import { extractApiErrorMessage, localizeServerMessage } from '@/utils/error'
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
    return config.value.clientSecretMasked || t('googleDrive.savedSecretPlaceholder')
  }
  return 'GOCSPX-...'
})

function formatGb(bytes: number | undefined): string {
  if (!bytes || bytes <= 0) return '0.0 GB'
  return `${(bytes / (1024 * 1024 * 1024)).toFixed(1)} GB`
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
    configFeedback.value = { type: 'error', message: t('account.couldNotCopyToTheClipboard') }
  }
}

async function handleSaveConfig(): Promise<void> {
  if (!clientId.value.trim()) {
    configFeedback.value = { type: 'error', message: t('googleDrive.enterYourClientId') }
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
    configFeedback.value = { type: 'success', message: t('googleDrive.oauth2CredentialsSaved') }
    emit('updated')
  } catch (err) {
    configFeedback.value = {
      type: 'error',
      message: extractApiErrorMessage(err, t('googleDrive.couldNotSaveTheCredentials')),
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
      message: extractApiErrorMessage(
        err,
        t('googleDrive.couldNotGenerateTheGoogleDriveAuthorizationUrl'),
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
        ? t('googleDrive.restoredGoogleDriveFilesLocallyAndDisconnected', { restoredCount: res.restoredCount }, res.restoredCount)
        : t('googleDrive.disconnectedGoogleDriveOauthRemoteFilesRemainOn'),
    }
    emit('updated')
  } catch (err) {
    testFeedback.value = {
      type: 'error',
      message: extractApiErrorMessage(err, t('googleDrive.couldNotDisconnectGoogleDrive')),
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
          ? t('googleDrive.freeTotal', { free: formatGb(free), total: formatGb(total) })
          : localizeServerMessage(res.message, t('googleDrive.theConnectionIsWorking'))
      testFeedback.value = {
        type: 'success',
        message: t('googleDrive.connectionTestDetails', { emailPart, quotaPart }),
      }
      emit('updated')
    } else {
      testFeedback.value = {
        type: 'error',
        message: localizeServerMessage(res.error || res.message, t('googleDrive.theConnectionTestFailed')),
      }
    }
  } catch (err) {
    testFeedback.value = {
      type: 'error',
      message: extractApiErrorMessage(err, t('googleDrive.couldNotTestTheGoogleDriveConnection')),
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
        message: t('googleDrive.noFoldersFoundCreateAFolderBelow'),
      }
    }
  } catch (err) {
    folderFeedback.value = {
      type: 'error',
      message: extractApiErrorMessage(err, t('directoryPicker.couldNotLoadFolders')),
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
      message: t('googleDrive.setAsTheDestinationFolder', { resolvedName, resolvedId }),
    }
    await loadConfig()
    emit('updated')
  } catch (err) {
    folderFeedback.value = {
      type: 'error',
      message: extractApiErrorMessage(err, t('googleDrive.couldNotSetTheDestinationFolder')),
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
      message: t('googleDrive.createdAndSelected', { resolvedName, resolvedId }),
    }
    await loadConfig()
    emit('updated')
  } catch (err) {
    folderFeedback.value = {
      type: 'error',
      message: extractApiErrorMessage(err, t('googleDrive.couldNotCreateAndSelectTheFolder')),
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
        <h2 class="text-[var(--text-sm)] font-semibold">{{ t('googleDrive.coldStorage') }}</h2>
        <p class="text-[var(--text-2xs)] text-[var(--muted-foreground)] mt-0.5">
          {{ t('googleDrive.chunkedEncryptionWithTinkStreamingaeadAes256Gcm') }}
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
        {{ gdrive?.connected ? t('googleDrive.connected') : t('googleDrive.disconnected') }}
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
        <h3 class="text-[var(--text-xs)] font-semibold">{{ t('googleDrive.1SetUpOauth2Credentials') }}</h3>
        <a
          href="https://console.cloud.google.com/apis/credentials"
          target="_blank"
          rel="noopener noreferrer"
          class="inline-flex items-center gap-1 px-2.5 py-1 rounded-[var(--radius-sm)] border border-[var(--border)] bg-[var(--background)] hover:bg-[var(--card-hover)] text-[var(--link)] text-[var(--text-2xs)] font-medium"
        >
          {{ t('googleDrive.googleCloudConsoleGetCredentials') }}
        </a>
      </div>

      <div class="space-y-1">
        <label for="gdrive-redirect-uri" class="block text-[var(--text-2xs)] text-[var(--muted-foreground)]">
          {{ t('googleDrive.authorizedRedirectUriCopyThisIntoGoogleCloud') }}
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
            {{ t('googleDrive.currentAddress') }}
          </button>
          <button
            type="button"
            class="px-2.5 h-8 rounded-[var(--radius-sm)] border border-[var(--border)] bg-[var(--background)] hover:bg-[var(--card-hover)] text-[var(--text-2xs)] shrink-0"
            @click="handleCopyRedirectUri"
          >
            {{ copiedUri ? t('googleDrive.copied') : t('common.copy') }}
          </button>
        </div>
      </div>

      <div class="grid grid-cols-1 sm:grid-cols-2 gap-2.5">
        <div class="space-y-1">
          <label for="gdrive-client-id" class="block text-[var(--text-2xs)] text-[var(--muted-foreground)]">{{ t('googleDrive.clientId') }}</label>
          <input
            id="gdrive-client-id"
            v-model="clientId"
            type="text"
            placeholder="1234567890-xxx.apps.googleusercontent.com"
            class="w-full h-8 px-2.5 rounded-[var(--radius-sm)] bg-[var(--background)] border border-[var(--border)] font-mono-code text-[var(--text-2xs)]"
          />
        </div>
        <div class="space-y-1">
          <label for="gdrive-client-secret" class="block text-[var(--text-2xs)] text-[var(--muted-foreground)]">{{ t('googleDrive.clientSecret') }}</label>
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
          {{ savingConfig ? t('common.saving') : t('googleDrive.saveCredentials') }}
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
          <h3 class="text-[var(--text-xs)] font-semibold">{{ t('googleDrive.2ConnectYourAccountAndCheckTheConnection') }}</h3>
          <p class="text-[var(--text-2xs)] text-[var(--muted-foreground)]">
            {{ t('googleDrive.usesTheLimitedOauth2DriveFileScope') }}
          </p>
        </div>
        <div class="flex flex-wrap items-center gap-2">
          <button
            type="button"
            :disabled="testing"
            class="px-3 py-1.5 rounded-[var(--radius-sm)] border border-[var(--border)] bg-[var(--background)] hover:bg-[var(--card-hover)] font-medium disabled:opacity-50"
            @click="handleTestConnection"
          >
            {{ testing ? t('googleDrive.testing') : t('googleDrive.testConnection') }}
          </button>
          <button
            v-if="gdrive?.connected"
            type="button"
            :disabled="disconnecting"
            class="px-3 py-1.5 rounded-[var(--radius-sm)] border border-[var(--danger-border)] text-[var(--danger-foreground)] hover:bg-[var(--danger-subtle)] font-medium disabled:opacity-50"
            @click="showDisconnectModal = true"
          >
            {{ t('googleDrive.disconnect') }}
          </button>
          <button
            type="button"
            :disabled="connecting"
            class="px-3 py-1.5 rounded-[var(--radius-sm)] bg-[var(--primary)] hover:bg-[var(--primary-hover)] text-[var(--primary-foreground)] font-medium disabled:opacity-50"
            @click="handleConnectGDrive"
          >
            {{ connecting ? t('googleDrive.opening') : t('googleDrive.connectGoogleDrive') }}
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
          <h3 class="text-[var(--text-xs)] font-semibold">{{ t('googleDrive.3SetAFolderForStorageAndBackups') }}</h3>
          <p class="text-[var(--text-2xs)] text-[var(--muted-foreground)]">
            {{ t('googleDrive.currentFolder') }}
            <span class="font-medium text-[var(--foreground)]">
              {{ currentFolderName || t('metadata.unspecified') }}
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
          {{ loadingFolders ? t('common.loading') : t('googleDrive.loadFolders') }}
        </button>
      </div>

      <div v-if="folders.length > 0" class="flex gap-2">
        <select
          v-model="selectedFolderId"
          class="flex-1 h-8 px-2.5 rounded-[var(--radius-sm)] bg-[var(--background)] border border-[var(--border)] text-[var(--text-2xs)]"
        >
          <option value="" disabled>{{ t('googleDrive.selectADriveFolder') }}</option>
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
          {{ t('googleDrive.setFolder') }}
        </button>
      </div>

      <div class="flex gap-2">
        <input
          v-model="newFolderName"
          type="text"
          :placeholder="t('googleDrive.enterANewFolderNameEGMungge')"
          class="flex-1 h-8 px-2.5 rounded-[var(--radius-sm)] bg-[var(--background)] border border-[var(--border)] text-[var(--text-2xs)]"
        />
        <button
          type="button"
          :disabled="!newFolderName.trim() || savingFolder"
          class="px-3 h-8 rounded-[var(--radius-sm)] border border-[var(--border)] bg-[var(--background)] hover:bg-[var(--card-hover)] font-medium text-[var(--text-2xs)] disabled:opacity-50 shrink-0"
          @click="handleCreateAndSelectFolder"
        >
          {{ t('googleDrive.createAndSelectFolder') }}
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
        :aria-label="t('googleDrive.chooseHowToDisconnectGoogleDrive')"
        class="w-full max-w-md rounded-[var(--radius-lg)] bg-[var(--card)] border border-[var(--border)] shadow-[var(--shadow-modal)] p-5 space-y-4"
      >
        <div class="flex items-center justify-between border-b border-[var(--card-border)] pb-3">
          <h3 class="text-[var(--text-sm)] font-semibold">{{ t('googleDrive.disconnectGoogleDrive') }}</h3>
          <button
            type="button"
            :aria-label="t('common.close')"
            :disabled="disconnecting"
            class="text-[var(--muted-foreground)] hover:text-[var(--foreground)]"
            @click="showDisconnectModal = false"
          >
            ✕
          </button>
        </div>

        <p class="text-[var(--muted-foreground)] leading-relaxed">
          {{ t('googleDrive.disconnectLinkedChapters', { count: gdrive?.gdriveChapterCount ?? 0 }) }}
        </p>

        <div class="space-y-2">
          <button
            type="button"
            :disabled="disconnecting"
            class="w-full p-3 rounded-[var(--radius-md)] border border-[var(--primary-border)] bg-[var(--primary-subtle)] hover:opacity-90 text-left space-y-0.5 disabled:opacity-50"
            @click="handleDisconnectGDrive(true)"
          >
            <div class="font-semibold text-[var(--foreground)]">
              {{ disconnecting ? t('googleDrive.restoringFilesLocallyAndDisconnecting') : t('googleDrive.1RestoreLocallyAndDisconnectRecommended') }}
            </div>
            <div class="text-[var(--text-2xs)] text-[var(--muted-foreground)]">
              {{ t('googleDrive.downloadAndDecryptTheEncryptedFilesToPermanent') }}
            </div>
          </button>

          <button
            type="button"
            :disabled="disconnecting"
            class="w-full p-3 rounded-[var(--radius-md)] border border-[var(--danger-border)] hover:bg-[var(--danger-subtle)] text-left space-y-0.5 disabled:opacity-50"
            @click="handleDisconnectGDrive(false)"
          >
            <div class="font-semibold text-[var(--danger-foreground)]">
              {{ t('googleDrive.2DisconnectOauthImmediately') }}
            </div>
            <div class="text-[var(--text-2xs)] text-[var(--muted-foreground)]">
              {{ t('googleDrive.removeTheOauthTokenAndKeepFilesOn') }}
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
            {{ t('common.cancel') }}
          </button>
        </div>
      </div>
    </div>
  </div>
</template>
