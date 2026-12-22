<template>
  <v-card
    class="slm-preview pa-5"
    tag="aside"
    :aria-label="$t('devices.preview')"
  >
    <header>
      <span class="slm-card__icon"><v-icon icon="mdi-monitor" /></span>
      <div>
        <h2>{{ device.hostname || device.ip }}</h2>
        <span class="text-muted">{{ device.product }}</span>
      </div>
      <v-btn
        icon="mdi-close"
        variant="text"
        size="small"
        :aria-label="$t('devices.previewClose')"
        @click="emit('close')"
      />
    </header>
    <DeviceFacts :device="device" />
    <div>
      <h3>{{ $t('devices.services') }}</h3>
      <p
        v-for="service in services"
        :key="service.id"
      >
        {{ service.metaData?.service_name ?? service.id }}
      </p>
      <p
        v-if="services.length === 0"
        class="text-muted"
      >
        {{ $t('devices.none') }}
      </p>
    </div>
    <v-btn
      color="primary"
      prepend-icon="mdi-arrow-right"
      :to="`/resources/instances/${device.id}`"
    >
      {{ $t('devices.open') }}
    </v-btn>
  </v-card>
</template>

<script setup lang="ts">
import {computed} from 'vue';
import type {DeviceItem} from '@/api/resource-management/resourceQueryApi';
import DeviceFacts from '@/components/resources/DeviceFacts.vue';
import {useServiceInstancesStore} from '@/stores/serviceInstancesStore';

const props = defineProps<{device: DeviceItem}>();
const emit = defineEmits<{close: []}>();
const serviceInstancesStore = useServiceInstancesStore();
const services = computed(() => serviceInstancesStore.services.filter(({resourceId}) => resourceId === props.device.id));
</script>

<style lang="scss">
.slm-preview {
  position: sticky;
  top: 80px;
  display: grid;
  gap: 16px;

  header { display: flex; gap: 12px; align-items: center; }
  header > div { flex: 1; min-width: 0; }
  h2 { font-size: 17px; font-weight: 600; color: rgb(var(--v-theme-heading)); overflow-wrap: anywhere; }
  h3 { font-size: 14px; font-weight: 600; color: rgb(var(--v-theme-heading)); }
}
</style>
