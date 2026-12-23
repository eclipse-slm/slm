<template>
  <base-status-chip
    v-if="result"
    :tone="TONES[result] ?? 'neutral'"
    :text="$t(`services.orderResult.${result}`)"
  />
  <span v-else>–</span>
</template>

<script setup lang="ts">
/** Result of a service order (deploy, update, rollback, undeploy). */
const TONES: Record<string, 'success' | 'error'> = {SUCCESSFULL: 'success', FAILED: 'error'};

defineProps<{ result?: string | null }>();
</script>
