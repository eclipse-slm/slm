<template>
  <div class="slm-filters">
    <v-text-field
      id="device-search"
      :model-value="search"
      class="slm-filters__search"
      :placeholder="$t('devices.search')"
      :aria-label="$t('devices.search')"
      prepend-inner-icon="mdi-magnify"
      density="compact"
      hide-details
      clearable
      @update:model-value="onSearch"
    />
    <v-autocomplete
      v-for="field in fields"
      :id="`device-filter-${field.key}`"
      :key="field.key"
      :model-value="field.value ?? null"
      :items="field.items"
      :placeholder="field.label"
      :aria-label="field.label"
      density="compact"
      hide-details
      clearable
      @update:model-value="field.set"
    />
    <v-btn
      v-if="isFiltered(filter)"
      prepend-icon="mdi-close"
      @click="emit('update:filter', {})"
    >
      {{ $t('devices.clear') }}
    </v-btn>
    <slot />
  </div>
</template>

<script setup lang="ts">
import {computed, ref, watch} from 'vue';
import {useI18n} from 'vue-i18n';
import {useDebounceFn} from '@vueuse/core';
import type {DeviceFacets, DeviceFilter} from '@/api/resource-management/resourceQueryApi';
import {isFiltered, withExtensions, type CoreFilterKey} from '@/components/resources/list/deviceListQuery';
import {useLocations} from '@/components/resources/useLocations';
import {deviceExtensions} from '@/customization/devices';
import {useCapabilitiesStore} from '@/stores/capabilitiesStore';

interface Item {
  value: string;
  title: string;
}

const props = defineProps<{filter: DeviceFilter, facets?: DeviceFacets}>();
const emit = defineEmits<{'update:filter': [DeviceFilter]}>();

const {t, n} = useI18n();
const {nodes, locationPath} = useLocations();
const capabilitiesStore = useCapabilitiesStore();

const search = ref(props.filter.q ?? '');
watch(() => props.filter.q, q => {
  search.value = q ?? '';
});
const submitSearch = useDebounceFn(() => set('q', search.value.trim()), 250);

function onSearch(value: string | null) {
  search.value = value ?? '';
  submitSearch();
}

function set(key: CoreFilterKey, value: string | null) {
  if ((props.filter[key] ?? '') !== (value ?? '')) {
    emit('update:filter', {...props.filter, [key]: value || undefined});
  }
}

function setExtension(key: string, value: string | null) {
  if ((props.filter.extensions?.[key] ?? '') !== (value ?? '')) {
    emit('update:filter', withExtensions(props.filter, {...props.filter.extensions, [key]: value}));
  }
}

const withCount = (title: string, count: number) => `${title} (${n(count)})`;

/** The chosen value stays in the list with 0 devices, so the filter never disappears. */
function withChosen(items: Item[], chosen: string | undefined, title: (value: string) => string | undefined): Item[] {
  return chosen && !items.some(({value}) => value === chosen)
    ? [...items, {value: chosen, title: withCount(title(chosen) ?? t('devices.unknown'), 0)}]
    : items;
}

const capabilityName = (id: string) => capabilitiesStore.capabilityById(id)?.name;

const fields = computed(() => {
  // A location counts the devices of all locations below it as well
  const own = new Map((props.facets?.locations ?? []).map(({id, count}) => [id, count]));
  const total = (node: {id: string, children: typeof nodes.value}): number =>
    (own.get(node.id) ?? 0) + node.children.reduce((sum, child) => sum + total(child), 0);
  const locations = nodes.value.map(node => ({node, count: total(node)})).filter(({count}) => count > 0);
  const values = (list: {value: string, count: number}[] = []) =>
    list.map(({value, count}) => ({value, title: withCount(value, count)}));

  const core = [
    {
      key: 'locationId' as const,
      label: t('devices.anyLocation'),
      items: withChosen(locations.map(({node, count}) => ({value: node.id, title: withCount(locationPath(node.id)!, count)})), props.filter.locationId, locationPath),
    },
    {
      key: 'product' as const,
      label: t('devices.anyProduct'),
      items: withChosen(values(props.facets?.products), props.filter.product, value => value),
    },
    {
      key: 'manufacturer' as const,
      label: t('devices.anyManufacturer'),
      items: withChosen(values(props.facets?.manufacturers), props.filter.manufacturer, value => value),
    },
    {
      key: 'capabilityId' as const,
      label: t('devices.anyCapability'),
      items: withChosen((props.facets?.capabilities ?? []).map(({id, count}) => ({
        value: id,
        title: withCount(capabilityName(id) ?? t('devices.unknown'), count),
      })), props.filter.capabilityId, capabilityName),
    },
    {
      key: 'state' as const,
      label: t('devices.anyState'),
      items: withChosen((props.facets?.states ?? []).filter(({count}) => count > 0).map(({value, count}) => ({
        value,
        title: withCount(t(`devices.state.${value}`), count),
      })), props.filter.state, value => t(`devices.state.${value}`)),
    },
  ];
  return [
    ...core.map(field => ({...field, value: props.filter[field.key], set: (value: string | null) => set(field.key, value)})),
    ...(deviceExtensions.filters ?? []).map(({key, titleKey, valueKey}) => ({
      key,
      label: t(titleKey),
      items: withChosen((props.facets?.extensions?.[key] ?? []).filter(({count}) => count > 0).map(({value, count}) => ({
        value,
        title: withCount(t(valueKey(value)), count),
      })), props.filter.extensions?.[key], value => t(valueKey(value))),
      value: props.filter.extensions?.[key],
      set: (value: string | null) => setExtension(key, value),
    })),
  ];
});
</script>

<style lang="scss">
.slm-filters {
  display: grid;
  gap: 8px;
  grid-template-columns: repeat(auto-fill, minmax(min(200px, 100%), 1fr));
  align-items: center;

  &__search { grid-column: span 2; }

  // the empty input of a closed filter would take the room of the chosen value
  .v-autocomplete .v-field--dirty:not(.v-field--focused) input {
    flex: 0 0 0;
    min-width: 0;
    padding: 0;
  }

  @media (max-width: 760px) {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}
</style>
