<script setup lang="ts">
import { t } from '@/i18n'
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { useAuthStore } from '@/stores/auth'
import BrandLogo from '@/components/BrandLogo.vue'
import LanguageSelect from '@/components/LanguageSelect.vue'

const route = useRoute()
const router = useRouter()
const authStore = useAuthStore()

const username = ref('')
const password = ref('')
const passwordConfirm = ref('')
const errorMessage = ref<string | null>(null)

const isSetupMode = computed(() => authStore.setupRequired)

onMounted(async () => {
  if (!authStore.initialized) {
    await authStore.checkStatus()
  }
})

async function handleSubmit(): Promise<void> {
  errorMessage.value = null

  if (isSetupMode.value) {
    if (password.value.length < 8) {
      errorMessage.value = 'login.passwordLengthError'
      return
    }
    if (password.value !== passwordConfirm.value) {
      errorMessage.value = 'login.passwordMismatch'
      return
    }
  }

  try {
    if (isSetupMode.value) {
      await authStore.setupAdmin({
        username: username.value.trim(),
        password: password.value,
      })
    } else {
      await authStore.login({
        username: username.value.trim(),
        password: password.value,
      })
    }
    const rawRedirect = route.query.redirect
    const redirect =
      typeof rawRedirect === 'string' &&
      rawRedirect.startsWith('/') &&
      !rawRedirect.startsWith('//') &&
      !rawRedirect.startsWith('/login')
        ? rawRedirect
        : '/'
    await router.push(redirect)
  } catch {
    errorMessage.value = isSetupMode.value
      ? 'login.setupFailed'
      : 'login.signInFailed'
  }
}
</script>

<template>
  <div class="min-h-screen flex items-center justify-center p-4 bg-[var(--background)]">
    <div
      class="w-full max-w-sm p-6 rounded-[var(--radius-lg)] bg-[var(--card)] border border-[var(--border)] shadow-[var(--shadow-md)] space-y-5"
    >
      <div class="space-y-2 text-center">
        <div class="flex justify-center">
          <BrandLogo :size="44" show-wordmark direction="column" wordmark-size="lg" />
        </div>
        <h1 class="text-[var(--text-xs)] font-medium text-[var(--muted-foreground)]">
          {{ isSetupMode ? t('login.setupTitle') : t('login.signInTitle') }}
        </h1>
        <p v-if="isSetupMode" class="text-[var(--text-xs)] text-[var(--muted-foreground)]">
          {{ t('login.setupIntro') }}
        </p>
      </div>

      <div
        v-if="isSetupMode"
        class="p-2.5 rounded-[var(--radius-md)] border text-[var(--text-2xs)]"
        style="
          background-color: var(--info-subtle);
          border-color: var(--info-border);
          color: var(--info-foreground);
        "
      >
        {{ t('login.registrationNotice') }}
      </div>

      <form class="space-y-3 text-[var(--text-xs)]" @submit.prevent="handleSubmit">
        <div class="space-y-1">
          <label for="username" class="block text-[var(--muted-foreground)] font-medium">
            {{ t('common.username') }}
          </label>
          <input
            id="username"
            v-model="username"
            type="text"
            required
            autocomplete="username"
            placeholder="admin"
            class="w-full h-9 px-3 rounded-[var(--radius-sm)] bg-[var(--background)] border border-[var(--border)] text-[var(--foreground)] placeholder-[var(--placeholder)] focus:border-[var(--primary)]"
          />
        </div>

        <div class="space-y-1">
          <label for="password" class="block text-[var(--muted-foreground)] font-medium">
            {{ t('common.password') }}
          </label>
          <input
            id="password"
            v-model="password"
            type="password"
            required
            :autocomplete="isSetupMode ? 'new-password' : 'current-password'"
            :placeholder="isSetupMode ? t('login.passwordLengthPlaceholder') : t('login.passwordPlaceholder')"
            class="w-full h-9 px-3 rounded-[var(--radius-sm)] bg-[var(--background)] border border-[var(--border)] text-[var(--foreground)] placeholder-[var(--placeholder)] focus:border-[var(--primary)]"
          />
        </div>

        <div v-if="isSetupMode" class="space-y-1">
          <label for="password-confirm" class="block text-[var(--muted-foreground)] font-medium">
            {{ t('login.confirmPassword') }}
          </label>
          <input
            id="password-confirm"
            v-model="passwordConfirm"
            type="password"
            required
            autocomplete="new-password"
            :placeholder="t('login.confirmPasswordPlaceholder')"
            class="w-full h-9 px-3 rounded-[var(--radius-sm)] bg-[var(--background)] border border-[var(--border)] text-[var(--foreground)] placeholder-[var(--placeholder)] focus:border-[var(--primary)]"
          />
        </div>

        <p v-if="errorMessage" class="text-[var(--danger-foreground)] text-[var(--text-xs)]">
          {{ t(errorMessage) }}
        </p>

        <button
          type="submit"
          :disabled="authStore.loading"
          class="w-full h-9 rounded-[var(--radius-sm)] bg-[var(--primary)] hover:bg-[var(--primary-hover)] text-[var(--primary-foreground)] font-semibold disabled:opacity-50 transition-colors"
        >
          {{
            authStore.loading
              ? t('common.working')
              : isSetupMode
                ? t('login.createAdmin')
                : t('login.signIn')
          }}
        </button>
      </form>
      <div class="flex justify-end">
        <LanguageSelect />
      </div>
    </div>
  </div>
</template>
