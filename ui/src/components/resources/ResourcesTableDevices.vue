<template>
  <v-card class="slm-devices">
    <v-progress-linear
      v-if="loading"
      class="slm-devices__progress"
      indeterminate
      color="secondary"
      height="2"
    />
    <v-table
      id="resource-table-devices"
      class="slm-stack"
      hover
    >
      <thead>
        <tr>
          <th class="slm-devices__check">
            <v-checkbox-btn
              :model-value="pageSelected"
              :indeterminate="!pageSelected && items.some(({id}) => selected.has(id!))"
              :aria-label="$t('devices.selectPage')"
              @update:model-value="selectPage"
            />
          </th>
          <th
            v-for="column in columns"
            :key="column.key"
            :aria-sort="column.sort === sort ? (direction === 'asc' ? 'ascending' : 'descending') : undefined"
          >
            <button
              v-if="column.sort"
              type="button"
              class="slm-devices__sort"
              @click="emit('sort', column.sort, column.sort === sort && direction === 'asc' ? 'desc' : 'asc')"
            >
              {{ column.title }}
              <v-icon
                v-if="column.sort === sort"
                :icon="direction === 'asc' ? 'mdi-arrow-up' : 'mdi-arrow-down'"
                size="16"
              />
            </button>
            <template v-else>
              {{ column.title }}
            </template>
          </th>
          <th><span class="d-sr-only">{{ $t('devices.actions') }}</span></th>
        </tr>
      </thead>
      <tbody>
        <tr
          v-for="device in items"
          :key="device.id"
          :class="{'slm-devices__row--active': device.id === active}"
          @click="emit('open', device)"
        >
          <td
            class="slm-devices__check"
            @click.stop
          >
            <v-checkbox-btn
              :model-value="selected.has(device.id!)"
              :aria-label="$t('devices.select', {name: name(device)})"
              @update:model-value="value => select(device.id!, value)"
            />
          </td>
          <td>
            <router-link
              class="slm-devices__name"
              :to="`/resources/instances/${device.id}`"
              @click.stop
            >
              {{ name(device) }}
            </router-link>
            <small class="mono text-muted">{{ device.ip }}</small>
          </td>
          <td
            v-if="!hidden.includes('product')"
            :data-label="$t('devices.product')"
          >
            <span>{{ device.product ?? $t('devices.unknown') }}</span>
            <small class="text-muted">{{ device.manufacturer }}</small>
          </td>
          <td
            v-if="!hidden.includes('location')"
            :data-label="$t('devices.location')"
          >
            <span :class="{'text-muted': !device.locationId}">{{ locationPath(device.locationId) ?? $t('devices.notSet') }}</span>
          </td>
          <td
            v-if="!hidden.includes('capabilities')"
            :data-label="$t('devices.capabilities')"
          >
            <DeviceCapabilities
              :ids="device.capabilityServiceIds"
              :max="2"
            />
          </td>
          <td
            v-if="!hidden.includes('firmware')"
            :data-label="$t('devices.firmware')"
          >
            <DeviceFirmware
              :version="device.firmwareVersion"
              :available="device.availableFirmwareVersion"
            />
          </td>
          <td
            v-for="column in extensionColumns"
            :key="column.key"
            :data-label="$t(column.titleKey)"
          >
            <component
              :is="column.component"
              :device="device"
            />
          </td>
          <td
            class="slm-devices__actions"
            @click.stop
          >
            <DeviceRowActions
              :resource-id="device.id!"
              :resource="device"
              :extra-items="deviceExtensions.rowActions(device, tab => router.push({path: `/resources/instances/${device.id}`, query: {tab}}))"
            />
          </td>
        </tr>
      </tbody>
    </v-table>
    <footer
      v-if="total > size"
      class="slm-pager"
    >
      <span class="text-muted">{{ $t('devices.range', {from: $n(page * size + 1), to: $n(Math.min(total, (page + 1) * size)), total: $n(total)}) }}</span>
      <v-btn
        icon="mdi-chevron-left"
        variant="text"
        :disabled="page === 0"
        :aria-label="$t('devices.previousPage')"
        @click="emit('page', page - 1)"
      />
      <v-btn
        icon="mdi-chevron-right"
        variant="text"
        :disabled="(page + 1) * size >= total"
        :aria-label="$t('devices.nextPage')"
        @click="emit('page', page + 1)"
      />
    </footer>
  </v-card>
</template>

<script setup lang="ts">
/** One page of the devices. Sorting and paging are done by the server, the selection survives paging. */
import {computed} from 'vue';
import {useI18n} from 'vue-i18n';
import {useRouter} from 'vue-router';
import type {DeviceItem, DeviceSort} from '@/api/resource-management/resourceQueryApi';
import DeviceCapabilities from '@/components/resources/DeviceCapabilities.vue';
import DeviceFirmware from '@/components/resources/DeviceFirmware.vue';
import DeviceRowActions from '@/components/resources/capabilities/DeviceRowActions.vue';
import {useDeviceColumns} from '@/components/resources/list/useDeviceColumns';
import {useLocations} from '@/components/resources/useLocations';
import {deviceExtensions} from '@/customization/devices';

const props = defineProps<{
  items: DeviceItem[];
  total: number;
  page: number;
  size: number;
  sort?: DeviceSort;
  direction?: 'asc' | 'desc';
  loading?: boolean;
  /** Device shown in the preview */
  active?: string;
}>();
const emit = defineEmits<{
  open: [DeviceItem];
  sort: [DeviceSort, 'asc' | 'desc'];
  page: [number];
}>();
const selected = defineModel<Set<string>>('selected', {required: true});

const {t} = useI18n();
const router = useRouter();
const {locationPath} = useLocations();
const {hidden} = useDeviceColumns();
const extensionColumns = computed(() => deviceExtensions.columns.filter(({key}) => !hidden.value.includes(key)));

const columns = computed(() => ([
  {key: 'device', title: t('devices.device'), sort: 'hostname'},
  {key: 'product', title: t('devices.product'), sort: 'product'},
  {key: 'location', title: t('devices.location'), sort: 'location'},
  {key: 'capabilities', title: t('devices.capabilities')},
  {key: 'firmware', title: t('devices.firmware'), sort: 'firmwareVersion'},
  ...deviceExtensions.columns.map(({key, titleKey}) => ({key, title: t(titleKey)})),
] as {key: string, title: string, sort?: DeviceSort}[]).filter(({key}) => !hidden.value.includes(key)));

const name = (device: DeviceItem) => device.hostname || device.ip || device.id!;
const pageSelected = computed(() => props.items.length > 0 && props.items.every(({id}) => selected.value.has(id!)));

function select(id: string, value: boolean) {
  const next = new Set(selected.value);
  if (value) {
    next.add(id);
  } else {
    next.delete(id);
  }
  selected.value = next;
}

function selectPage(value: boolean) {
  const next = new Set(selected.value);
  props.items.forEach(({id}) => (value ? next.add(id!) : next.delete(id!)));
  selected.value = next;
}
</script>

<style lang="scss">
.slm-devices {
  position: relative;

  &__progress { position: absolute !important; top: 0; z-index: 1; }
  &__check { width: 48px; }
  &__sort { display: inline-flex; gap: 4px; align-items: center; font-weight: inherit; }
  &__name { white-space: nowrap; font-weight: 600; color: rgb(var(--v-theme-heading)); text-decoration: none; }
  &__name:hover { text-decoration: underline; }
  &__row--active { background: rgb(var(--v-theme-active)); }

  tbody tr { cursor: pointer; }
  tbody td { padding-block: 8px !important; }
  tbody td small { display: block; font-size: 12.5px; }

  @media (max-width: 760px) {
    tbody > tr { position: relative; }
    .slm-devices__actions { position: absolute; top: 8px; right: 8px; }
    tbody td small { display: inline; margin-left: 8px; }
  }
}

.slm-pager {
  display: flex;
  gap: 4px;
  align-items: center;
  justify-content: flex-end;
  padding: 8px 16px;
  border-top: 1px solid rgb(var(--v-theme-line));
}
</style>
