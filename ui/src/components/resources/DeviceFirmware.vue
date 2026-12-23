<template>
  <span class="slm-firmware">
    <span
      v-if="version"
      class="mono"
    >{{ version }}</span>
    <span
      v-else
      class="text-muted"
    >{{ $t('devices.unknown') }}</span>
    <base-status-chip
      v-if="available"
      tone="warning"
      icon="mdi-arrow-up"
      :text="available"
      :title="$t('devices.updateAvailable', {version: available})"
    />
  </span>
</template>

<script setup lang="ts">
defineProps<{version?: string | null, available?: string | null}>();
</script>

<style lang="scss">
.slm-firmware { display: inline-flex; flex-wrap: wrap; gap: 4px 8px; align-items: center; }
</style>
