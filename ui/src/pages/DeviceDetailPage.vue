<template>
  <base-empty-state
    v-if="failedToLoad"
    icon="mdi-cloud-alert-outline"
    :title="$t('devices.openFailed')"
    :text="$t('devices.openFailedText')"
  >
    <v-btn @click="load(id)">
      {{ $t('devices.retry') }}
    </v-btn>
  </base-empty-state>

  <base-empty-state
    v-else-if="missing"
    icon="mdi-monitor-off"
    :title="$t('devices.notFound')"
    :text="$t('devices.notFoundText')"
  >
    <v-btn to="/resources/instances">
      {{ $t('devices.showAll') }}
    </v-btn>
  </base-empty-state>

  <v-skeleton-loader
    v-else-if="!device"
    type="heading, table-row-divider@6"
  />

  <template v-else>
    <base-page-header
      :title="device.hostname || device.ip || id"
      :back="{title: $t('devices.title'), to: '/resources/instances'}"
    >
      <template #text>
        {{ [device.product, locationPath(device.locationId) ?? $t('devices.state.NO_LOCATION')].filter(Boolean).join(' · ') }} ·
        <span class="mono">{{ device.ip }}</span>
      </template>
      <ChangeControlToggle :resource-id="id" />
      <DeviceRowActions
        :resource-id="id"
        :resource="device"
        :extra-items="actions"
      />
    </base-page-header>

    <v-tabs
      :model-value="tab"
      show-arrows
      @update:model-value="value => openTab(value as string)"
    >
      <v-tab
        v-for="entry in tabs"
        :id="`device-tab-${entry.key}`"
        :key="entry.key"
        :value="entry.key"
      >
        {{ $t(entry.titleKey) }}
      </v-tab>
    </v-tabs>

    <div
      v-if="tab === 'overview'"
      class="slm-two"
    >
      <v-card class="pa-5">
        <DeviceFacts
          :device="device"
          without-basics
        >
          <template #location>
            {{ locationPath(device.locationId) ?? $t('devices.notSet') }}
            <v-btn
              variant="text"
              size="small"
              @click="showLocation = true"
            >
              {{ $t('devices.changeLocation') }}
            </v-btn>
          </template>
        </DeviceFacts>
        <v-divider class="my-4" />
        <DeviceInfoCommonView :resource-id="id" />
      </v-card>
      <DeviceRecentJobs :resource-id="id" />
    </div>
    <v-card
      v-else
      class="pa-5"
    >
      <component
        :is="current.component"
        :key="`${id}-${tab}`"
        :resource-id="id"
        v-bind="deviceExtensions.tabs.includes(current) ? {resource: device} : {}"
      />
    </v-card>

    <BulkLocationDialog
      :show="showLocation"
      :resource-ids="[id]"
      :current="device.locationId"
      @closed="showLocation = false"
    />
    <ResourcesDeleteDialog
      :show="showDelete"
      :resource-ids="[id]"
      @canceled="showDelete = false"
      @completed="onDeleted"
    />
  </template>
</template>

<script setup lang="ts">
import {computed, ref, watch} from 'vue';
import {useI18n} from 'vue-i18n';
import {useRoute, useRouter} from 'vue-router';
import type {DeviceItem} from '@/api/resource-management/resourceQueryApi';
import ChangeControlToggle from '@/components/change_requests/ChangeControlToggle.vue';
import DeviceFacts from '@/components/resources/DeviceFacts.vue';
import DeviceRecentJobs from '@/components/resources/DeviceRecentJobs.vue';
import DeviceServices from '@/components/resources/DeviceServices.vue';
import ResourcesDeleteDialog from '@/components/resources/ResourcesDeleteDialog.vue';
import DeviceRowActions from '@/components/resources/capabilities/DeviceRowActions.vue';
import DeviceInfoCapabilitiesView from '@/components/resources/deviceinfo/DeviceInfoCapabilitiesView.vue';
import DeviceInfoCredentialsView from '@/components/resources/deviceinfo/DeviceInfoCredentialsView.vue';
import DeviceInfoHardwareView from '@/components/resources/deviceinfo/DeviceInfoHardwareView.vue';
import DeviceInfoInterfacesView from '@/components/resources/deviceinfo/DeviceInfoInterfacesView.vue';
import DeviceInfoNameplateView from '@/components/resources/deviceinfo/DeviceInfoNameplateView.vue';
import DeviceInfoSubmodelsView from '@/components/resources/deviceinfo/DeviceInfoSubmodelsView.vue';
import DeviceInfoCommonView from '@/components/resources/deviceinfo/common/DeviceInfoCommonView.vue';
import DeviceInfoFirmwareView from '@/components/resources/deviceinfo/firmware/DeviceInfoFirmwareView.vue';
import BulkLocationDialog from '@/components/resources/list/BulkLocationDialog.vue';
import {useLocations} from '@/components/resources/useLocations';
import {deviceExtensions, type DeviceTab} from '@/customization/devices';
import {useCapabilitiesStore} from '@/stores/capabilitiesStore';
import {useResourceDevicesStore} from '@/stores/resourceDevicesStore';
import DeviceUtils from '@/utils/deviceUtils';

const {t} = useI18n();
const route = useRoute();
const router = useRouter();
const store = useResourceDevicesStore();
const {locationPath} = useLocations();

const id = computed(() => route.params.id as string);
const missing = ref(false);
const failedToLoad = ref(false);
const showDelete = ref(false);
const showLocation = ref(false);

const known = (value?: string) => (value && value !== 'N/A' ? value : undefined);

const device = computed<DeviceItem | undefined>(() => {
  const resource = store.resourceById(id.value);
  const firmware = store.firmwareUpdateInformationOfResource(id.value);
  return resource && {
    ...resource,
    product: known(DeviceUtils.getProduct(id.value)),
    manufacturer: known(DeviceUtils.getManufacturer(id.value)),
    firmwareVersion: resource.firmwareVersion ?? firmware.currentFirmwareVersion?.version,
    availableFirmwareVersion: firmware.firmwareUpdateStatus === 'UPDATE_AVAILABLE' ? firmware.latestFirmwareVersion?.version : undefined,
  };
});

const tabs = computed<DeviceTab[]>(() => [
  {key: 'overview', titleKey: 'devices.tabs.overview', component: DeviceFacts},
  {key: 'services', titleKey: 'devices.tabs.services', component: DeviceServices},
  {key: 'capabilities', titleKey: 'devices.tabs.capabilities', component: DeviceInfoCapabilitiesView},
  {key: 'firmware', titleKey: 'devices.tabs.firmware', component: DeviceInfoFirmwareView},
  {key: 'nameplate', titleKey: 'devices.tabs.nameplate', component: DeviceInfoNameplateView},
  {key: 'hardware', titleKey: 'devices.tabs.hardware', component: DeviceInfoHardwareView},
  {key: 'credentials', titleKey: 'devices.tabs.credentials', component: DeviceInfoCredentialsView},
  {key: 'submodels', titleKey: 'devices.tabs.submodels', component: DeviceInfoSubmodelsView},
  {key: 'interfaces', titleKey: 'devices.tabs.interfaces', component: DeviceInfoInterfacesView},
  ...deviceExtensions.tabs.filter(({visible}) => !visible || visible(device.value!)),
]);
const current = computed(() => tabs.value.find(({key}) => key === route.query.tab) ?? tabs.value[0]);
const tab = computed(() => current.value.key);
const openTab = (key: string) => router.replace({query: key === 'overview' ? {} : {tab: key}});

const actions = computed(() => [
  ...deviceExtensions.rowActions(device.value!, openTab),
  {key: 'delete', title: t('devices.delete'), icon: 'mdi-delete-outline', color: 'error', onClick: () => {
    showDelete.value = true;
  }},
]);

async function load(next: string) {
  missing.value = false;
  failedToLoad.value = false;
  const found = await store.loadDevice(next);
  if (id.value === next && !found && !store.resourceById(next)) {
    failedToLoad.value = Boolean(store.failedDevices[next]);
    missing.value = !failedToLoad.value;
  }
}

watch(id, next => {
  if (next) {
    void load(next);
  }
}, {immediate: true});

// Removed while the page is open
watch(() => store.resourceById(id.value), (next, previous) => {
  missing.value = !next && !!previous && !showDelete.value;
});

function onDeleted() {
  showDelete.value = false;
  if (!store.resourceById(id.value)) {
    router.push('/resources/instances');
  }
}

void useCapabilitiesStore().updateStore();
</script>
