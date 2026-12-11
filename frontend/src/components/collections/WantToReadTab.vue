<script setup lang="ts">
import { t } from '@/i18n'
import SeriesCard from '@/components/SeriesCard.vue'
import { getCoverImageUrl } from '@/api/library'
import type { Series } from '@/types/models'

defineProps<{
  items: Series[]
}>()

const emit = defineEmits<{
  openSeries: [series: Series]
}>()
</script>

<template>
  <div>
    <div
      v-if="items.length > 0"
      class="grid grid-cols-2 sm:grid-cols-4 md:grid-cols-5 lg:grid-cols-6 gap-3.5"
    >
      <SeriesCard
        v-for="s in items"
        :key="s.id"
        variant="compact"
        :series="s"
        :cover-url="getCoverImageUrl(s.coverPath, s.updatedAt)"
        @open="emit('openSeries', s)"
        @open-detail="emit('openSeries', s)"
      />
    </div>
    <div
      v-else
      class="p-8 text-center rounded-[var(--radius-lg)] bg-[var(--card)] border border-[var(--border)] text-[var(--muted-foreground)]"
    >
      {{ t('wantToRead.noTitlesOnYourWantToReadList') }}
    </div>
  </div>
</template>
