<template>
  <v-autocomplete
    v-model="model"
    v-model:search="search"
    :items="items"
    :loading="loading"
    :multiple="multiple"
    :chips="multiple"
    :closable-chips="multiple"
    item-title="title"
    item-value="value"
    no-filter
    :no-data-text="$t('shell.searchEmpty')"
    prepend-inner-icon="mdi-monitor"
  >
    <template #append-item>
      <p
        v-if="total > devices.length"
        class="px-4 py-2 text-muted"
      >
        {{ $t('shell.moreDevices', {count: devices.length, total}) }}
      </p>
    </template>
  </v-autocomplete>
</template>

<script setup lang="ts">
/** Choice of one or several devices. The server searches while typing, so it also works with thousands of devices. */
import {computed, ref, toRef} from 'vue';
import type {DeviceFilter, DeviceItem} from '@/api/resource-management/resourceQueryApi';
import {useDeviceNamesStore} from '@/stores/deviceNamesStore';
import {useDeviceSearch} from '@/utils/deviceSearch';

const props = withDefaults(defineProps<{
  multiple?: boolean;
  filter?: DeviceFilter;
  /** Devices that cannot be chosen, e.g. members of a cluster */
  itemDisabled?: (device: DeviceItem) => boolean;
}>(), {multiple: false, filter: () => ({}), itemDisabled: () => false});

const model = defineModel<string | string[] | null>({default: null});
const search = ref('');
const names = useDeviceNamesStore();
const {devices, total, loading} = useDeviceSearch(search, 20, {whenEmpty: true, filter: toRef(props, 'filter')});

// Chosen devices stay in the list, so their names are shown even if they do not match the text
const items = computed(() => {
  const chosen = [model.value ?? []].flat().map(id => ({value: id, title: names.nameOf(id) ?? id, props: {}}));
  const found = devices.value.map(device => ({
    value: device.id,
    title: device.hostname || device.ip || device.id,
    props: {subtitle: [device.ip, device.product].filter(Boolean).join(' · '), disabled: props.itemDisabled(device)},
  }));
  return [...found, ...chosen.filter(item => !found.some(entry => entry.value === item.value))];
});
</script>
