<template>
  <aside
    class="slm-preview"
    :aria-label="label"
  >
    <header>
      <span class="slm-card__icon"><v-icon :icon="icon" /></span>
      <div>
        <h2>{{ title }}</h2>
        <span class="text-muted">{{ subtitle }}</span>
      </div>
      <v-btn
        v-for="button in buttons"
        :key="button.icon"
        :icon="button.icon"
        variant="text"
        size="small"
        :disabled="button.disabled"
        :aria-label="button.title"
        :title="button.title"
        @click="button.onClick"
      />
    </header>

    <div class="slm-preview__body">
      <slot />
    </div>

    <footer>
      <v-btn
        block
        color="primary"
        prepend-icon="mdi-arrow-right"
        :to="to"
      >
        {{ openTitle }}
      </v-btn>
    </footer>
  </aside>
</template>

<script setup lang="ts">
/**
 * Preview of a row of a list, see useListPreview. Lies above the list, so that the table keeps its size; previous and
 * next refer to the rows the list shows.
 */
import {computed, onBeforeUnmount, onMounted} from 'vue';

const props = defineProps<{
  label: string;
  icon: string;
  title: string;
  subtitle?: string;
  /** Page of the object */
  to: string;
  openTitle: string;
  previousTitle: string;
  nextTitle: string;
  closeTitle: string;
  first?: boolean;
  last?: boolean;
}>();
const emit = defineEmits<{close: [], step: [by: number]}>();

const buttons = computed(() => [
  {icon: 'mdi-chevron-up', title: props.previousTitle, disabled: props.first, onClick: () => emit('step', -1)},
  {icon: 'mdi-chevron-down', title: props.nextTitle, disabled: props.last, onClick: () => emit('step', 1)},
  {icon: 'mdi-close', title: props.closeTitle, disabled: false, onClick: () => emit('close')},
]);

// Esc closes a menu or dialog above the panel first
const onKey = (event: KeyboardEvent) => {
  if (event.key === 'Escape' && !document.querySelector('.v-overlay--active')) {
    emit('close');
  }
};
onMounted(() => window.addEventListener('keydown', onKey, true));
onBeforeUnmount(() => window.removeEventListener('keydown', onKey, true));
</script>

<style lang="scss">
.slm-preview {
  position: fixed;
  top: var(--v-layout-top, 60px);
  right: 0;
  bottom: 0;
  z-index: 1002;
  display: flex;
  flex-direction: column;
  width: 400px;
  background: rgb(var(--v-theme-surface));
  border-left: 1px solid rgb(var(--v-theme-line));
  box-shadow: -12px 0 32px rgb(0 0 0 / 14%);

  header { display: flex; gap: 4px; align-items: center; padding: 16px 28px 16px 20px; border-bottom: 1px solid rgb(var(--v-theme-line)); }
  header > div { flex: 1; min-width: 0; margin-left: 8px; }
  footer { padding: 16px 28px 16px 20px; border-top: 1px solid rgb(var(--v-theme-line)); }
  h2 { font-size: 17px; font-weight: 600; color: rgb(var(--v-theme-heading)); overflow-wrap: anywhere; }
  h3 { margin-bottom: 4px; font-size: 14px; font-weight: 600; color: rgb(var(--v-theme-heading)); }

  &__body { display: grid; flex: 1; gap: 24px; align-content: start; padding: 20px 28px 20px 20px; overflow-y: auto; }

  &__item {
    display: flex;
    gap: 12px;
    align-items: center;
    justify-content: space-between;
    padding: 8px 0;
    color: rgb(var(--v-theme-heading));
    text-decoration: none;
    overflow-wrap: anywhere;

    &:hover { text-decoration: underline; }
  }
}

.slm-preview-enter-active, .slm-preview-leave-active { transition: transform 0.2s ease, opacity 0.2s ease; }
.slm-preview-enter-from, .slm-preview-leave-to { opacity: 0; transform: translateX(40px); }

@media (prefers-reduced-motion: reduce) {
  .slm-preview-enter-active, .slm-preview-leave-active { transition: none; }
}
</style>
