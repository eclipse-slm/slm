<template>
  <div class="slm-width" role="group" aria-label="Width of the text">
    <button
      v-for="option in OPTIONS"
      :key="option.value"
      type="button"
      :aria-pressed="width === option.value"
      :aria-label="option.label"
      :title="option.label"
      @click="select(option.value)"
    >
      <svg viewBox="0 0 24 24" width="18" height="18" aria-hidden="true">
        <path :d="`M${12 - option.line} 7h${option.line * 2}M${12 - option.line} 12h${option.line * 2}M${12 - option.line} 17h${option.line * 2}`" />
      </svg>
    </button>
  </div>
</template>

<script setup lang="ts">
import { onMounted, ref } from 'vue';

// Also read by the script in the head of the page (config.mts), so that the page does not jump while it loads
const KEY = 'slm-docs-width';
const OPTIONS = [
  { value: 'narrow', label: 'Narrow text', line: 4 },
  { value: 'medium', label: 'Medium text', line: 7 },
  { value: 'wide', label: 'Wide text', line: 10 }
];
const width = ref('medium');

onMounted(() => { width.value = document.documentElement.dataset.slmWidth ?? 'medium'; });

function select(value: string) {
  width.value = value;
  document.documentElement.dataset.slmWidth = value;
  try {
    localStorage.setItem(KEY, value);
  } catch {
    // Storage is blocked: the choice lasts until the page is reloaded
  }
}
</script>
