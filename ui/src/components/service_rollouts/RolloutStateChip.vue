<template>
  <base-status-chip
    :tone="rolloutStateTone(state)"
    :icon="rolloutStateIcon(state)"
    :live="state === 'RUNNING'"
    :text="state ? $t(`rollouts.state.${state}`) : '–'"
  />
</template>

<script setup lang="ts">
import {rolloutStateIcon, rolloutStateTone} from "@/components/service_rollouts/serviceRollouts";

/** State of a rollout or of one of its targets. */
defineProps<{ state?: string }>();
</script>
