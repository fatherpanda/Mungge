<script setup lang="ts">
import { t } from '@/i18n'
import type { ImportAction } from '@/api/chapterImports'

defineProps<{ chapterId: number; isAdmin: boolean }>()
const emit = defineEmits<{ manage: [action: ImportAction] }>()
</script>

<template>
  <details class="my-1 text-[var(--text-2xs)]" @click.stop @keydown.stop>
    <summary class="cursor-pointer">{{ t('imports.fileActions') }}</summary>
    <div class="mt-1 flex flex-wrap justify-start gap-2 whitespace-normal">
      <a :href="`/api/chapters/${chapterId}/download`" download class="underline">{{ t('imports.download') }}</a>
      <template v-if="isAdmin">
        <button type="button" class="underline" @click="emit('manage', 'RELINK')">{{ t('imports.relink') }}</button>
        <button type="button" class="underline" @click="emit('manage', 'REPLACE')">{{ t('imports.replace') }}</button>
      </template>
    </div>
  </details>
</template>
