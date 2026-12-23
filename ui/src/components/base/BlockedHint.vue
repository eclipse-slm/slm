<template>
  <span
    class="slm-blocked-hint"
    role="status"
  >
    <template v-if="show">
      <v-icon
        icon="mdi-information-outline"
        size="18"
      />
      <span><slot>{{ text ?? $t('shell.incomplete') }}</slot></span>
    </template>
  </span>
</template>

<script setup lang="ts">
/** Next to the main button of a dialog: why it cannot be used yet. */
defineProps<{show: boolean, text?: string}>();
</script>

<style lang="scss">
.slm-blocked-hint {
  display: inline-flex;
  flex: 1 1 220px;
  gap: 8px;
  align-items: center;
  min-width: 0;
  color: rgb(var(--v-theme-muted));
  font-size: 14px;
  line-height: 1.35;
}
</style>
