<script setup lang="ts">
import { computed } from 'vue'

const props = withDefaults(
  defineProps<{
    size?: number
    showWordmark?: boolean
    direction?: 'row' | 'column'
    wordmarkSize?: 'sm' | 'md' | 'lg'
  }>(),
  {
    size: 28,
    showWordmark: false,
    direction: 'row',
    wordmarkSize: 'md',
  },
)

const wordmarkClass = computed(() => {
  if (props.wordmarkSize === 'lg') return 'text-[22px]'
  if (props.wordmarkSize === 'sm') return 'text-[15px]'
  return 'text-[16px]'
})
</script>

<template>
  <span
    class="inline-flex items-center shrink-0"
    :class="direction === 'column' ? 'flex-col gap-2' : 'gap-2'"
  >
    <svg
      :width="size"
      :height="size"
      viewBox="0 0 64 64"
      fill="none"
      xmlns="http://www.w3.org/2000/svg"
      class="shrink-0"
      aria-hidden="true"
    >
      <rect x="2" y="2" width="60" height="60" rx="14" fill="#0284c7" />
      <g fill="#ffffff">
        <circle cx="22.5" cy="24.5" r="5.5" />
        <circle cx="32.5" cy="20.5" r="8" />
        <circle cx="42" cy="25" r="5" />
        <rect x="22.5" y="23.5" width="19.5" height="6.5" />
      </g>
      <path d="M13 32.5C19 32.5 25.8 33.8 30.8 37.5V50.5C25.8 47.2 19 46 13 46V32.5Z" fill="#bae6fd" />
      <path d="M51 32.5C45 32.5 38.2 33.8 33.2 37.5V50.5C38.2 47.2 45 46 51 46V32.5Z" fill="#bae6fd" />
      <path
        d="M15.5 49.5C21 49.6 26.8 50.8 32 53.5C37.2 50.8 43 49.6 48.5 49.5"
        stroke="#ffffff"
        stroke-width="2"
        stroke-linecap="round"
      />
    </svg>
    <span
      v-if="showWordmark"
      class="brand-wordmark text-[var(--foreground)] select-none"
      :class="wordmarkClass"
    >
      Mung<span class="brand-accent">ge</span>
    </span>
  </span>
</template>

<style scoped>
.brand-wordmark {
  font-family: var(--font-sans);
  font-weight: 800;
  letter-spacing: -0.04em;
  line-height: 1;
}

.brand-accent {
  color: #38bdf8;
}

:global([data-theme='light']) .brand-accent {
  color: #0284c7;
}
</style>
