<script setup lang="ts">
import { t } from '@/i18n'
import { formatAccessRating, formatUserRole } from '@/utils/formatters'
import { ref } from 'vue'
import { regenerateOpdsApiKey } from '@/api/admin'
import { changePassword } from '@/api/auth'
import { extractApiErrorMessage } from '@/utils/error'
import { useAuthStore } from '@/stores/auth'
import AppIcon from '@/components/AppIcon.vue'
import SettingsAppCard from '@/components/settings/SettingsAppCard.vue'

const authStore = useAuthStore()

const libraryViewDraft = ref(authStore.defaultLibraryView)
const savingLibraryView = ref(false)
const libraryViewFeedback = ref<{ message: string; failed: boolean } | null>(null)

const opdsUrl = ref('')
const newlyIssuedKey = ref<string | null>(null)
const copying = ref(false)
const regenerating = ref(false)
const notice = ref<string | null>(null)

const currentPassword = ref('')
const newPassword = ref('')
const confirmNewPassword = ref('')
const changingPassword = ref(false)
const passwordFeedback = ref<{ message: string; failed: boolean } | null>(null)

async function handleChangePassword(): Promise<void> {
  if (changingPassword.value) return
  passwordFeedback.value = null

  if (newPassword.value.length < 6) {
    passwordFeedback.value = { message: t('account.passwordLengthError'), failed: true }
    return
  }
  if (newPassword.value !== confirmNewPassword.value) {
    passwordFeedback.value = { message: t('account.passwordMismatch'), failed: true }
    return
  }

  changingPassword.value = true
  try {
    await changePassword(currentPassword.value, newPassword.value)
    currentPassword.value = ''
    newPassword.value = ''
    confirmNewPassword.value = ''
    passwordFeedback.value = { message: t('account.passwordChanged'), failed: false }
  } catch (err) {
    passwordFeedback.value = {
      message: extractApiErrorMessage(err, t('account.couldNotChangePassword')),
      failed: true,
    }
  } finally {
    changingPassword.value = false
  }
}

async function saveLibraryView(): Promise<void> {
  if (savingLibraryView.value || libraryViewDraft.value === authStore.defaultLibraryView) return
  savingLibraryView.value = true
  libraryViewFeedback.value = null
  try {
    await authStore.updateDefaultLibraryView(libraryViewDraft.value)
    libraryViewFeedback.value = { message: t('account.savedTheDefaultLibraryView'), failed: false }
  } catch {
    libraryViewFeedback.value = { message: t('account.couldNotSaveTheDefaultLibraryView'), failed: true }
  } finally {
    savingLibraryView.value = false
  }
}

async function handleCopyUrl(): Promise<void> {
  if (!opdsUrl.value) return
  try {
    await navigator.clipboard.writeText(opdsUrl.value)
    copying.value = true
    setTimeout(() => {
      copying.value = false
    }, 1800)
  } catch {
    notice.value = t('account.couldNotCopyToTheClipboard')
  }
}

async function handleRegenerateKey(): Promise<void> {
  regenerating.value = true
  notice.value = null
  try {
    const res = await regenerateOpdsApiKey()
    newlyIssuedKey.value = res.apiKey
    if (res.opdsUrl) {
      opdsUrl.value = new URL(new URL(res.opdsUrl).pathname, window.location.origin).href
    }
  } catch {
    notice.value = t('account.couldNotRegenerateTheOpdsApiKey')
  } finally {
    regenerating.value = false
  }
}
</script>

<template>
  <div class="space-y-5 text-[var(--text-xs)]">
    <!-- Account Summary -->
    <div class="p-4 rounded-[var(--radius-lg)] bg-[var(--card)] border border-[var(--border)] space-y-3">
      <h2 class="text-[var(--text-sm)] font-semibold">{{ t('account.accountAndReadingDefaults') }}</h2>
      <div class="grid grid-cols-1 sm:grid-cols-3 gap-3">
        <div class="p-3 rounded-[var(--radius-md)] bg-[var(--background)] border border-[var(--card-border)]">
          <div class="text-[var(--text-2xs)] text-[var(--muted-foreground)]">{{ t('common.username') }}</div>
          <div class="mt-1 font-semibold">{{ authStore.user?.username ?? '-' }}</div>
        </div>
        <div class="p-3 rounded-[var(--radius-md)] bg-[var(--background)] border border-[var(--card-border)]">
          <div class="text-[var(--text-2xs)] text-[var(--muted-foreground)]">{{ t('account.role') }}</div>
          <div class="mt-1 font-semibold">{{ authStore.user ? formatUserRole(authStore.user.role) : '-' }}</div>
        </div>
        <div class="p-3 rounded-[var(--radius-md)] bg-[var(--background)] border border-[var(--card-border)]">
          <div class="text-[var(--text-2xs)] text-[var(--muted-foreground)]">{{ t('account.allowedAgeRating') }}</div>
          <div class="mt-1 font-semibold">{{ authStore.user ? formatAccessRating(authStore.user.maxAgeRating) : '-' }}</div>
        </div>
      </div>

      <form class="border-t border-[var(--border)] pt-3 space-y-2" @submit.prevent="saveLibraryView">
        <label for="default-library-view" class="block font-semibold">{{ t('account.defaultLibraryView') }}</label>
        <p id="default-library-view-help" class="text-[var(--muted-foreground)]">
          {{ t('account.thisAppliesInANewBrowserAView') }}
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
            <option value="grid">{{ t('common.gridView') }}</option>
            <option value="list">{{ t('common.listView') }}</option>
          </select>
          <button
            type="submit"
            :disabled="savingLibraryView || libraryViewDraft === authStore.defaultLibraryView"
            class="h-8 px-3 rounded-[var(--radius-sm)] bg-[var(--primary)] hover:bg-[var(--primary-hover)] text-[var(--primary-foreground)] font-semibold disabled:opacity-50"
          >
            {{ savingLibraryView ? t('common.savingEllipsis') : t('common.save') }}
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

    <!-- App Installation & Display Settings -->
    <SettingsAppCard />

    <!-- Password Change -->
    <div class="p-4 rounded-[var(--radius-lg)] bg-[var(--card)] border border-[var(--border)] space-y-3">
      <h2 class="text-[var(--text-sm)] font-semibold">{{ t('account.changePassword') }}</h2>
      <form class="space-y-3 max-w-sm" @submit.prevent="handleChangePassword">
        <div class="space-y-1">
          <label for="account-current-password" class="block text-[var(--muted-foreground)] font-medium">
            {{ t('account.currentPassword') }}
          </label>
          <input
            id="account-current-password"
            v-model="currentPassword"
            type="password"
            required
            autocomplete="current-password"
            class="w-full h-8 px-2.5 rounded-[var(--radius-sm)] bg-[var(--background)] border border-[var(--border)]"
            @input="passwordFeedback = null"
          />
        </div>
        <div class="space-y-1">
          <label for="account-new-password" class="block text-[var(--muted-foreground)] font-medium">
            {{ t('account.newPassword') }}
          </label>
          <input
            id="account-new-password"
            v-model="newPassword"
            type="password"
            required
            minlength="6"
            autocomplete="new-password"
            :placeholder="t('account.newPasswordPlaceholder')"
            class="w-full h-8 px-2.5 rounded-[var(--radius-sm)] bg-[var(--background)] border border-[var(--border)]"
            @input="passwordFeedback = null"
          />
        </div>
        <div class="space-y-1">
          <label for="account-confirm-new-password" class="block text-[var(--muted-foreground)] font-medium">
            {{ t('account.confirmNewPassword') }}
          </label>
          <input
            id="account-confirm-new-password"
            v-model="confirmNewPassword"
            type="password"
            required
            minlength="6"
            autocomplete="new-password"
            :placeholder="t('account.confirmNewPasswordPlaceholder')"
            class="w-full h-8 px-2.5 rounded-[var(--radius-sm)] bg-[var(--background)] border border-[var(--border)]"
            @input="passwordFeedback = null"
          />
        </div>
        <div class="flex items-center gap-2">
          <button
            type="submit"
            :disabled="changingPassword"
            class="h-8 px-3 rounded-[var(--radius-sm)] bg-[var(--primary)] hover:bg-[var(--primary-hover)] text-[var(--primary-foreground)] font-semibold disabled:opacity-50"
          >
            {{ changingPassword ? t('common.savingEllipsis') : t('account.updatePassword') }}
          </button>
        </div>
        <p
          v-if="passwordFeedback"
          :role="passwordFeedback.failed ? 'alert' : 'status'"
          :class="passwordFeedback.failed ? 'text-[var(--danger-foreground)]' : 'text-[var(--muted-foreground)]'"
        >
          {{ passwordFeedback.message }}
        </p>
      </form>
    </div>

    <!-- OPDS Integration -->
    <div class="p-4 rounded-[var(--radius-lg)] bg-[var(--card)] border border-[var(--border)] space-y-3">
      <div class="flex flex-wrap items-center justify-between gap-2">
        <h2 class="text-[var(--text-sm)] font-semibold">{{ t('account.opds12ReaderIntegration') }}</h2>
        <button
          type="button"
          :disabled="regenerating"
          class="w-8 h-8 rounded-[var(--radius-sm)] border border-[var(--border)] bg-[var(--background)] hover:bg-[var(--card-hover)] inline-flex items-center justify-center disabled:opacity-50"
          :title="regenerating ? t('account.generating') : t('account.regenerateApiKey')"
          :aria-label="t('account.regenerateApiKey')"
          @click="handleRegenerateKey"
        >
          <AppIcon name="refresh" :size="15" />
        </button>
      </div>

      <div class="flex items-center gap-2">
        <code
          class="flex-1 px-3 py-2 rounded-[var(--radius-sm)] bg-[var(--background)] border border-[var(--border)] font-mono-code text-[var(--text-2xs)] truncate"
        >
          {{ opdsUrl || t('account.generateCatalogUrl') }}
        </code>
        <button
          type="button"
          class="w-8 h-8 rounded-[var(--radius-sm)] bg-[var(--primary)] hover:bg-[var(--primary-hover)] text-[var(--primary-foreground)] inline-flex items-center justify-center shrink-0"
          :title="copying ? t('common.copied') : t('account.copyUrl')"
          :aria-label="copying ? t('common.copied') : t('account.copyUrl')"
          :disabled="!opdsUrl"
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
        <div class="font-semibold">{{ t('account.aNewOpdsApiKeyWasIssuedIt') }}</div>
        <code class="block font-mono-code text-[var(--text-2xs)] break-all text-[var(--foreground)]">
          {{ newlyIssuedKey }}
        </code>
      </div>

      <p v-if="notice" class="text-[var(--danger-foreground)]">{{ notice }}</p>
    </div>
  </div>
</template>
