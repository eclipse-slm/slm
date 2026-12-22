<template>
  <base-status-chip
    v-if="capability"
    :tone="STATES[capabilityService.status ?? 'UNKNOWN'].tone"
    :icon="STATES[capabilityService.status ?? 'UNKNOWN'].icon"
    :text="capability.name"
    :title="$t(`devices.capabilityState.${capabilityService.status ?? 'UNKNOWN'}`)"
  />
</template>

<script setup lang="ts">
import {computed} from 'vue';
import {useCapabilitiesStore} from '@/stores/capabilitiesStore';
import type {CapabilityServiceDTO} from '@/api/resource-management/client';

const STATES = {
  READY: {tone: 'neutral', icon: 'mdi-check'},
  INSTALL: {tone: 'info', icon: 'mdi-progress-download'},
  UNINSTALL: {tone: 'warning', icon: 'mdi-minus'},
  UNKNOWN: {tone: 'neutral', icon: 'mdi-help'},
  FAILED: {tone: 'error', icon: 'mdi-alert-circle-outline'},
} as const;

const props = defineProps<{capabilityService: CapabilityServiceDTO}>();
const capabilitiesStore = useCapabilitiesStore();
const capability = computed(() => capabilitiesStore.capabilityById(props.capabilityService.capabilityId));
</script>
