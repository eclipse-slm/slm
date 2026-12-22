<template>
  <div class="d-flex flex-column ga-4">
    <p class="text-muted mb-0">
      {{ $t('catalog.order.matching', {count: format(targets.length), total: format(total ?? targets.length)}) }}
    </p>
    <div
      v-if="targets.length > 1"
      class="d-flex flex-wrap ga-3"
    >
      <v-text-field
        v-model="search"
        class="slm-order-filter"
        prepend-inner-icon="mdi-magnify"
        :placeholder="$t('catalog.order.search')"
        :aria-label="$t('catalog.order.search')"
        hide-details
        clearable
      />
      <v-autocomplete
        v-if="sites.length > 0"
        v-model="locationId"
        class="slm-order-filter"
        :items="sites"
        :label="$t('catalog.order.site')"
        hide-details
        clearable
      />
    </div>

    <v-progress-linear
      v-if="loadingNames"
      indeterminate
      color="secondary"
    />
    <!-- Sorted by name: shown when all are known, otherwise the entries would move while the user selects -->
    <div
      v-else
      class="slm-order-targets"
    >
      <label
        v-for="target in page"
        :key="target.id"
        :class="{selected: chosen.has(target.id)}"
      >
        <input
          type="checkbox"
          :checked="chosen.has(target.id)"
          @change="toggle(target.id)"
        >
        <span>
          <strong>{{ target.name }}</strong>
          <small class="text-muted">{{ target.detail }}</small>
        </span>
      </label>
    </div>
    <p
      v-if="!loadingNames && found.length === 0"
      class="text-muted mb-0"
    >
      {{ $t('catalog.order.noneFound') }}
    </p>

    <v-pagination
      v-if="pages > 1"
      v-model="pageNumber"
      :length="pages"
      :total-visible="mobile ? 3 : 6"
      density="comfortable"
    />

    <div class="d-flex flex-wrap align-center ga-2">
      <strong>{{ $t('catalog.order.selected', {count: format(model.length)}, model.length) }}</strong>
      <v-btn
        v-if="found.length > 1"
        size="small"
        @click="model = [...new Set([...model, ...found.map(target => target.id)])]"
      >
        {{ $t('catalog.order.selectAll', {count: format(found.length)}) }}
      </v-btn>
      <template v-if="model.length > 0 && targets.length > 1">
        <v-btn
          size="small"
          :prepend-icon="onlySelected ? 'mdi-check' : undefined"
          :aria-pressed="onlySelected"
          @click="onlySelected = !onlySelected"
        >
          {{ $t('catalog.order.onlySelected') }}
        </v-btn>
        <v-btn
          size="small"
          @click="model = []"
        >
          {{ $t('catalog.order.clear') }}
        </v-btn>
      </template>
    </div>
  </div>
</template>

<script setup lang="ts">
/** Choice of the devices of an order from those that meet the requirements; made for thousands of them. */
import {computed, ref, watch} from 'vue';
import {useI18n} from 'vue-i18n';
import resourceQueryApi from '@/api/resource-management/resourceQueryApi';
import logRequestError from '@/api/restApiHelper';
import type {OrderTarget} from '@/components/service_offerings/order/orderTargets';
import {useDeviceNamesStore} from '@/stores/deviceNamesStore';
import {useResourceClustersStore} from '@/stores/resourceClustersStore';
import {useResourceDevicesStore} from '@/stores/resourceDevicesStore';
import {useBreakpoints} from '@/app/useBreakpoints';

const PAGE = 12;

const props = defineProps<{
  targets: OrderTarget[];
  /** Number of all devices and clusters, also those that do not meet the requirements */
  total?: number;
}>();
const model = defineModel<string[]>({required: true});

const {locale} = useI18n();
const {mobile} = useBreakpoints();
const names = useDeviceNamesStore();
const clusters = useResourceClustersStore();
const devices = useResourceDevicesStore();

const search = ref<string | null>('');
const locationId = ref<string | null>(null);
/** Devices of the chosen site, undefined without a choice */
const inLocation = ref<Set<string>>();
const onlySelected = ref(false);
const pageNumber = ref(1);

const format = (value: number) => value.toLocaleString(locale.value);
const chosen = computed(() => new Set(model.value));

const named = computed(() => props.targets.map(target => {
  if (target.cluster) {
    const cluster = clusters.clusterById(target.id);
    return {...target, name: cluster?.name ?? target.id, detail: ['Cluster', cluster?.clusterType].filter(Boolean).join(' · ')};
  }
  const device = names.devices[target.id];
  return {...target, name: device?.hostname || device?.ip || target.id, detail: device?.hostname ? device.ip ?? '' : ''};
}).sort((a, b) => a.name < b.name ? -1 : 1));
const loadingNames = ref(true);

const found = computed(() => {
  const text = (search.value ?? '').trim().toLowerCase();
  return named.value.filter(target =>
    (!text || [target.name, target.detail, target.id].some(value => value.toLowerCase().includes(text)))
    && (!inLocation.value || inLocation.value.has(target.id))
    && (!onlySelected.value || chosen.value.has(target.id)));
});
const pages = computed(() => Math.ceil(found.value.length / PAGE));
const page = computed(() => found.value.slice((pageNumber.value - 1) * PAGE, pageNumber.value * PAGE));

const sites = computed(() => {
  const byId = new Map(devices.locations.map(location => [location.id, location]));
  return devices.locations.map(location => {
    const parent = byId.get((location as {parentId?: string}).parentId);
    return {value: location.id, title: parent ? `${parent.name} / ${location.name}` : location.name ?? ''};
  }).sort((a, b) => a.title.localeCompare(b.title));
});

watch(() => props.targets, async targets => {
  await names.ensure(targets.filter(target => !target.cluster).map(target => target.id));
  loadingNames.value = false;
}, {immediate: true});
watch([search, inLocation, onlySelected], () => { pageNumber.value = 1; });
watch(pages, count => { pageNumber.value = Math.max(1, Math.min(pageNumber.value, count)); });
watch(() => model.value.length, count => { onlySelected.value &&= count > 0; });

watch(locationId, async id => {
  if (!id) {
    inLocation.value = undefined;
    return;
  }
  try {
    const {ids} = await resourceQueryApi.ids({locationId: id});
    if (locationId.value === id) {
      inLocation.value = new Set(ids);
    }
  } catch (e) {
    logRequestError(e);
  }
});

function toggle(id: string) {
  model.value = chosen.value.has(id) ? model.value.filter(other => other !== id) : [...model.value, id];
}

if (devices.locations.length === 0) {
  devices.getLocations();
}
</script>

<style lang="scss">
.slm-order-filter { flex: 1 1 200px; }

.slm-order-targets {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(min(230px, 100%), 1fr));
  gap: 10px;

  label {
    display: flex;
    gap: 12px;
    align-items: center;
    min-height: 56px;
    padding: 8px 14px;
    border: 1px solid rgb(var(--v-theme-line));
    border-radius: 10px;
    cursor: pointer;

    &:hover { border-color: rgb(var(--v-theme-accent)); }
    &.selected { border-color: rgb(var(--v-theme-secondary)); background: rgb(var(--v-theme-active)); }
    > span { min-width: 0; overflow-wrap: anywhere; }
  }

  input { flex: none; width: 18px; height: 18px; accent-color: rgb(var(--v-theme-secondary)); }
  strong { display: block; font-weight: 500; }
}
</style>
