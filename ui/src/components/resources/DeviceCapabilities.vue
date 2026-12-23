<template>
  <span class="slm-capabilities">
    <CapabilityIcon
      v-for="service in shown"
      :key="service.id"
      :capability-service="service"
    />
    <span
      v-if="total > shown.length"
      class="text-muted"
    >+{{ total - shown.length }}</span>
    <span
      v-if="total === 0"
      class="text-muted"
    >{{ $t('devices.none') }}</span>
  </span>
</template>

<script setup lang="ts">
import {computed} from 'vue';
import CapabilityIcon from '@/components/resources/capabilities/CapabilityIcon.vue';
import {useCapabilitiesStore} from '@/stores/capabilitiesStore';

const props = defineProps<{ids?: string[], max?: number}>();
const capabilitiesStore = useCapabilitiesStore();
const services = computed(() => (props.ids ?? []).map(id => capabilitiesStore.capabilityServiceById(id)).filter(service => service !== undefined));
// Counts also the ones whose name is not loaded (yet): they must not look like "none"
const total = computed(() => props.ids?.length ?? 0);
const shown = computed(() => services.value.slice(0, props.max));
</script>

<style lang="scss">
.slm-capabilities { display: inline-flex; flex-wrap: wrap; gap: 4px; align-items: center; }
</style>
