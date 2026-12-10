<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { useAuthStore } from '@/stores/auth'
import BrandLogo from '@/components/BrandLogo.vue'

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
      errorMessage.value = '관리자 비밀번호는 8자 이상으로 입력해 주세요.'
      return
    }
    if (password.value !== passwordConfirm.value) {
      errorMessage.value = '비밀번호 확인이 일치하지 않습니다.'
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
      ? '초기 관리자 계정 생성에 실패했습니다. 서버 상태를 확인해 주세요.'
      : '로그인에 실패했습니다. 아이디와 비밀번호를 확인해 주세요.'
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
          {{ isSetupMode ? '최초 관리자 계정 생성' : '계정으로 로그인' }}
        </h1>
        <p v-if="isSetupMode" class="text-[var(--text-xs)] text-[var(--muted-foreground)]">
          최초 실행이 감지되었습니다. 서버를 관리할 관리자 계정을 등록해 주세요.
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
        최초 관리자 1인 가입 후에는 외부 회원가입이 자동으로 비활성화됩니다.
      </div>

      <form class="space-y-3 text-[var(--text-xs)]" @submit.prevent="handleSubmit">
        <div class="space-y-1">
          <label for="username" class="block text-[var(--muted-foreground)] font-medium">
            아이디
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
            비밀번호
          </label>
          <input
            id="password"
            v-model="password"
            type="password"
            required
            :autocomplete="isSetupMode ? 'new-password' : 'current-password'"
            :placeholder="isSetupMode ? '8자 이상 입력' : '비밀번호 입력'"
            class="w-full h-9 px-3 rounded-[var(--radius-sm)] bg-[var(--background)] border border-[var(--border)] text-[var(--foreground)] placeholder-[var(--placeholder)] focus:border-[var(--primary)]"
          />
        </div>

        <div v-if="isSetupMode" class="space-y-1">
          <label for="password-confirm" class="block text-[var(--muted-foreground)] font-medium">
            비밀번호 확인
          </label>
          <input
            id="password-confirm"
            v-model="passwordConfirm"
            type="password"
            required
            autocomplete="new-password"
            placeholder="비밀번호 재입력"
            class="w-full h-9 px-3 rounded-[var(--radius-sm)] bg-[var(--background)] border border-[var(--border)] text-[var(--foreground)] placeholder-[var(--placeholder)] focus:border-[var(--primary)]"
          />
        </div>

        <p v-if="errorMessage" class="text-[var(--danger-foreground)] text-[var(--text-xs)]">
          {{ errorMessage }}
        </p>

        <button
          type="submit"
          :disabled="authStore.loading"
          class="w-full h-9 rounded-[var(--radius-sm)] bg-[var(--primary)] hover:bg-[var(--primary-hover)] text-[var(--primary-foreground)] font-semibold disabled:opacity-50 transition-colors"
        >
          {{
            authStore.loading
              ? '처리 중...'
              : isSetupMode
                ? '관리자 계정 생성 및 시작'
                : '로그인'
          }}
        </button>
      </form>
    </div>
  </div>
</template>
