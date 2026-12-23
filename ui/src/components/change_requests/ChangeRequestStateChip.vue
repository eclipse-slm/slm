<template>
  <base-status-chip
    :tone="changeRequestStateTone(state)"
    :icon="changeRequestStateIcon(state)"
    :live="state === 'EXECUTING'"
    :text="state ? $t(`changes.state.${state}`) : '–'"
  />
</template>

<script setup lang="ts">
import {changeRequestStateIcon, changeRequestStateTone} from "@/utils/changeRequests";

defineProps<{ state?: string | null }>();
</script>
