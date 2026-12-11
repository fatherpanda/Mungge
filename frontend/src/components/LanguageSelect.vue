<script setup lang="ts">
import { useId } from 'vue'
import { locale, setLocale, t } from '@/i18n'

const selectId = useId()

function handleChange(event: Event): void {
  setLocale((event.target as HTMLSelectElement).value)
}
</script>

<template>
  <div class="inline-flex items-center gap-2 text-[var(--text-xs)] text-[var(--muted-foreground)]">
    <label :for="selectId">{{ t('common.language') }}</label>
    <select
      :id="selectId"
      :value="locale"
      class="h-8 px-2 rounded-[var(--radius-sm)] border border-[var(--border)] bg-[var(--background)] text-[var(--foreground)]"
      @change="handleChange"
    >
      <option value="ko" lang="ko">한국어</option>
      <option value="en" lang="en">English</option>
    </select>
  </div>
</template>
