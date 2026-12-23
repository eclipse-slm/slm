<template>
  <dl class="slm-facts">
    <template v-if="!withoutBasics">
      <dt>{{ $t('devices.ip') }}</dt>
      <dd class="mono">
        {{ device.ip ?? '–' }}
      </dd>
      <dt>{{ $t('devices.product') }}</dt>
      <dd>{{ device.product ?? $t('devices.unknown') }}</dd>
      <dt>{{ $t('devices.manufacturer') }}</dt>
      <dd>{{ device.manufacturer ?? $t('devices.unknown') }}</dd>
    </template>
    <dt>{{ $t('devices.location') }}</dt>
    <dd>
      <slot name="location">
        {{ locationPath(device.locationId) ?? $t('devices.notSet') }}
      </slot>
    </dd>
    <dt>{{ $t('devices.firmware') }}</dt>
    <dd>
      <DeviceFirmware
        :version="device.firmwareVersion"
        :available="device.availableFirmwareVersion"
      />
    </dd>
    <dt>{{ $t('devices.capabilities') }}</dt>
    <dd><DeviceCapabilities :ids="device.capabilityServiceIds" /></dd>
    <template
      v-for="column in deviceExtensions.columns"
      :key="column.key"
    >
      <dt>{{ $t(column.titleKey) }}</dt>
      <dd>
        <component
          :is="column.component"
          :device="device"
        />
      </dd>
    </template>
  </dl>
</template>

<script setup lang="ts">
import type {DeviceItem} from '@/api/resource-management/resourceQueryApi';
import DeviceCapabilities from '@/components/resources/DeviceCapabilities.vue';
import DeviceFirmware from '@/components/resources/DeviceFirmware.vue';
import {useLocations} from '@/components/resources/useLocations';
import {deviceExtensions} from '@/customization/devices';

// withoutBasics: product, manufacturer and address are shown (and edited) elsewhere on the page
defineProps<{device: DeviceItem, withoutBasics?: boolean}>();
const {locationPath} = useLocations();
</script>

<style lang="scss">
.slm-facts {
  display: grid;
  grid-template-columns: minmax(96px, auto) minmax(0, 1fr);
  gap: 10px 16px;

  dt { color: rgb(var(--v-theme-muted)); }
  dd { overflow-wrap: anywhere; }
}
</style>
