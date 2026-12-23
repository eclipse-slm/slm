<template>
  <div class="slm-locations">
    <div class="slm-locations__legend text-muted">
      <span><i class="bg-chart-1" />{{ $t('devices.upToDate') }}</span>
      <span><i class="bg-chart-3" />{{ $t('devices.state.UPDATE_AVAILABLE') }}</span>
      <v-spacer />
      <v-btn
        v-if="isAdmin"
        id="location-add"
        prepend-icon="mdi-plus"
        @click="edit()"
      >
        {{ $t('devices.locations.add') }}
      </v-btn>
    </div>

    <base-empty-state
      v-if="tree.length === 0"
      icon="mdi-map-marker-outline"
      :title="$t('devices.locations.empty')"
      :text="$t(isAdmin ? 'devices.locations.emptyText' : 'devices.locations.emptyTextUser')"
    />

    <v-card
      v-for="site in tree"
      :key="site.id"
      class="pa-5"
    >
      <header class="slm-locations__head">
        <h2>
          <router-link :to="listOf(site.id)">
            {{ site.name }}
          </router-link>
        </h2>
        <span class="text-muted">{{ $t('devices.locations.count', {count: $n(sum(site).devices), updates: $n(sum(site).updates)}, sum(site).devices) }}</span>
        <v-spacer />
        <RowActionsMenu
          v-if="isAdmin"
          :items="actions(site)"
        />
      </header>
      <div class="slm-tiles">
        <div
          v-for="area in below(site)"
          :key="area.id"
          class="slm-location slm-lift"
        >
          <router-link :to="listOf(area.id)">
            <b>{{ area.path.slice(1).join(' › ') || $t('devices.locations.direct') }}</b>
            <strong>{{ $n(area.devices) }}</strong>
            <span
              class="slm-location__bar"
              role="img"
              :aria-label="$t('devices.locations.count', {count: $n(area.devices), updates: $n(area.updates)}, area.devices)"
            >
              <i
                class="bg-chart-1"
                :style="{flex: area.devices - area.updates}"
              />
              <i
                v-if="area.updates"
                class="bg-chart-3"
                :style="{flex: area.updates}"
              />
            </span>
            <small class="text-muted">{{ area.updates ? $t('devices.locations.updates', {count: $n(area.updates)}, area.updates) : area.devices ? $t('devices.upToDate') : $t('devices.locations.noDevices') }}</small>
          </router-link>
          <RowActionsMenu
            v-if="area.node && isAdmin"
            :items="actions(area.node)"
          />
        </div>
      </div>
    </v-card>

    <v-card
      v-if="summary && summary.withoutLocation > 0"
      class="slm-locations__none pa-5"
      :to="{path: '/resources/instances', query: {condition: 'NO_LOCATION'}}"
    >
      <v-icon icon="mdi-map-marker-off-outline" />
      <span><b>{{ $t('devices.locations.without', {count: $n(summary.withoutLocation)}, summary.withoutLocation) }}</b>
        <small class="text-muted">{{ $t('devices.locations.assign') }}</small></span>
    </v-card>

    <LocationDialog
      :show="editing !== undefined"
      :location="editing"
      @closed="editing = undefined"
    />
    <ConfirmDialog
      :show="deleting !== undefined"
      :title="$t('devices.locations.delete')"
      :text="$t('devices.locations.deleteText', {name: deleting?.name})"
      :confirm-button-label="$t('devices.delete')"
      :cancel-button-label="$t('devices.cancel')"
      attention
      @canceled="deleting = undefined"
      @confirmed="remove"
    />
  </div>
</template>

<script setup lang="ts">
/** All locations with the number of devices and available updates. A tile opens the list of its devices. */
import {computed, ref, watch} from 'vue';
import {useI18n} from 'vue-i18n';
import {useDebounceFn} from '@vueuse/core';
import locationsApi, {type DeviceLocation} from '@/api/resource-management/locationsApi';
import resourceQueryApi, {type DeviceSummary} from '@/api/resource-management/resourceQueryApi';
import logRequestError from '@/api/restApiHelper';
import ConfirmDialog from '@/components/base/ConfirmDialog.vue';
import LocationDialog from '@/components/resources/list/LocationDialog.vue';
import {useLocations} from '@/components/resources/useLocations';
import RowActionsMenu from '@/components/tables/RowActionsMenu.vue';
import {useResourceDevicesStore} from '@/stores/resourceDevicesStore';
import {useUserStore} from '@/stores/userStore';
import {requestErrorText} from '@/utils/bulkRun';
import {flatten, type LocationNode} from '@/utils/locations';
import {useToast} from '@/utils/toast';

const {t} = useI18n();
const $toast = useToast();
const store = useResourceDevicesStore();
const {tree} = useLocations();
// Only administrators manage locations (checked by the server)
const isAdmin = computed(() => useUserStore().userRoles.includes('slm-admin'));
const summary = ref<DeviceSummary>();
const editing = ref<Partial<DeviceLocation>>();
const deleting = ref<DeviceLocation>();

const load = async () => {
  try {
    summary.value = await resourceQueryApi.summary();
  } catch (e) {
    logRequestError(e);
  }
};
void load();
watch(() => store.revision, useDebounceFn(load, 1000, {maxWait: 5000}));

const listOf = (locationId: string) => ({path: '/resources/instances', query: {location: locationId}});

function own(id: string) {
  const entry = summary.value?.locations.find(({locationId}) => locationId === id);
  return {devices: entry?.devices ?? 0, updates: entry?.updateAvailable ?? 0};
}

const sum = (node: LocationNode) => flatten([node]).map(({id}) => own(id))
  .reduce((a, b) => ({devices: a.devices + b.devices, updates: a.updates + b.updates}));

/** Tiles of a site: every location below it; devices directly at the site get a tile of their own. */
function below(site: LocationNode) {
  const direct = own(site.id);
  const areas = flatten(site.children).map(node => ({id: node.id, path: node.path, node, ...own(node.id)}));
  return direct.devices > 0 || areas.length === 0 ? [{id: site.id, path: [], node: undefined, ...direct}, ...areas] : areas;
}

const edit = (location: Partial<DeviceLocation> = {}) => {
  editing.value = location;
};

const actions = (location: DeviceLocation) => [
  {key: 'add', title: t('devices.locations.addBelow'), icon: 'mdi-plus', onClick: () => edit({parentId: location.id})},
  {key: 'edit', title: t('devices.locations.edit'), icon: 'mdi-pencil-outline', onClick: () => edit(location)},
  {key: 'delete', title: t('devices.delete'), icon: 'mdi-delete-outline', color: 'error', onClick: () => {
    deleting.value = location;
  }},
];

async function remove() {
  const location = deleting.value!;
  deleting.value = undefined;
  try {
    await locationsApi.remove(location.id);
    await store.getLocations();
  } catch (e) {
    const inUse = (e as {response?: {status?: number}}).response?.status === 409;
    $toast.error(inUse ? t('devices.locations.inUse', {name: location.name}) : requestErrorText(e));
  }
}
</script>

<style lang="scss">
.slm-locations {
  display: grid;
  gap: var(--slm-gap);

  &__legend { display: flex; flex-wrap: wrap; gap: 8px 18px; align-items: center; }
  &__legend > span > i { display: inline-block; width: 10px; height: 10px; margin-right: 6px; border-radius: 3px; }
  &__head { display: flex; flex-wrap: wrap; gap: 4px 12px; align-items: center; margin-bottom: 14px; }
  &__head h2 { font-size: 17px; font-weight: 600; }
  &__head a { color: rgb(var(--v-theme-heading)); text-decoration: none; }
  &__none { display: flex !important; gap: 14px; align-items: center; }
  &__none small { display: block; }
}

.slm-location {
  position: relative;
  border: 1px solid rgb(var(--v-theme-line));
  border-radius: 12px;

  > a { display: grid; gap: 6px; padding: 14px 16px; color: inherit; text-decoration: none; }
  > .v-btn { position: absolute; top: 8px; right: 8px; }
  b { padding-right: 32px; font-weight: 600; color: rgb(var(--v-theme-heading)); overflow-wrap: anywhere; }
  strong { font-size: 24px; font-weight: 600; line-height: 1.1; color: rgb(var(--v-theme-heading)); }

  &__bar { display: flex; gap: 2px; height: 6px; }
  &__bar i { border-radius: 3px; }
}
</style>
