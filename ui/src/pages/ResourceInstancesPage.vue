<template>
  <base-page-header
    :title="$t('devices.title')"
    :text="page ? $t('devices.intro', {count: $n(page.total)}) : $t('devices.introEmpty')"
  >
    <v-btn-toggle
      :model-value="view"
      density="compact"
      mandatory
      :aria-label="$t('devices.view')"
      @update:model-value="setView"
    >
      <v-btn
        value="list"
        prepend-icon="mdi-format-list-bulleted"
      >
        {{ $t('devices.list') }}
      </v-btn>
      <v-btn
        id="devices-view-locations"
        value="locations"
        prepend-icon="mdi-map-marker-outline"
      >
        {{ $t('devices.locations.title') }}
      </v-btn>
    </v-btn-toggle>
    <RowActionsMenu :items="pageActions" />
    <v-btn
      id="resources-button-add-resource"
      color="primary"
      prepend-icon="mdi-plus"
      @click="showCreateDialog = true"
    >
      {{ $t('devices.add') }}
    </v-btn>
  </base-page-header>

  <GatedResourceJobsTable />

  <DeviceLocations v-if="view === 'locations'" />

  <template v-else>
    <v-alert
      v-if="failed"
      type="error"
    >
      {{ $t('devices.loadFailed') }}
      <template #append>
        <v-btn @click="load()">
          {{ $t('devices.retry') }}
        </v-btn>
      </template>
    </v-alert>

    <v-skeleton-loader
      v-if="!page && loading"
      type="heading, table-row-divider@8"
    />

    <base-empty-state
      v-else-if="page && page.total === 0 && !filtered"
      icon="mdi-monitor"
      :title="$t('devices.empty')"
      :text="$t('devices.emptyText')"
    >
      <v-btn
        prepend-icon="mdi-radar"
        to="/discovery/inbox"
      >
        {{ $t('devices.scan') }}
      </v-btn>
    </base-empty-state>

    <template v-else-if="page">
      <SavedViews
        :filter="filter"
        :sort="request.sort"
        :direction="request.direction"
        @apply="applyView"
      />
      <DeviceFilters
        :filter="filter"
        :facets="facets"
        @update:filter="setFilter"
      />
      <div class="slm-devices-main">
        <DeviceBulkBar
          v-model:selected="selected"
          :total="page.total"
          :filter="filter"
          @done="load()"
        />
        <base-empty-state
          v-if="page.total === 0"
          icon="mdi-magnify-close"
          :title="$t('devices.noMatch')"
          :text="$t('devices.noMatchText')"
        >
          <v-btn @click="setFilter({})">
            {{ $t('devices.showAll') }}
          </v-btn>
        </base-empty-state>
        <ResourcesTableDevices
          v-else
          v-model:selected="selected"
          :items="page.items"
          :total="page.total"
          :page="page.page"
          :size="page.size"
          :sort="request.sort"
          :direction="request.direction"
          :loading="loading"
          :active="preview?.id"
          @open="open"
          @sort="setSort"
          @page="setPage"
        />
      </div>
      <Transition name="slm-preview">
        <DevicePreview
          v-if="preview"
          :device="preview"
          :first="previewIndex === 0"
          :last="previewIndex === page.items.length - 1"
          @close="previewId = undefined"
          @step="step"
        />
      </Transition>
    </template>
  </template>

  <DeviceCreateDialog
    :show="showCreateDialog"
    @canceled="showCreateDialog = false"
    @confirmed="showCreateDialog = false"
  />

  <ColumnsDialog
    :show="showColumns"
    @closed="showColumns = false"
  />
</template>

<script setup lang="ts">
import {computed, nextTick, ref, watch} from 'vue';
import {useI18n} from 'vue-i18n';
import {useRoute, useRouter} from 'vue-router';
import type {DeviceItem} from '@/api/resource-management/resourceQueryApi';
import ResourceManagementClient from '@/api/resource-management/resource-management-client';
import logRequestError from '@/api/restApiHelper';
import {useBreakpoints} from '@/app/useBreakpoints';
import GatedResourceJobsTable from '@/components/production_windows/GatedResourceJobsTable.vue';
import ResourcesTableDevices from '@/components/resources/ResourcesTableDevices.vue';
import DeviceCreateDialog from '@/components/resources/dialogs/DeviceCreateDialog.vue';
import ColumnsDialog from '@/components/resources/list/ColumnsDialog.vue';
import DeviceBulkBar from '@/components/resources/list/DeviceBulkBar.vue';
import DeviceFilters from '@/components/resources/list/DeviceFilters.vue';
import DeviceLocations from '@/components/resources/list/DeviceLocations.vue';
import DevicePreview from '@/components/resources/list/DevicePreview.vue';
import SavedViews from '@/components/resources/list/SavedViews.vue';
import {queryFromFilter, sameFilter} from '@/components/resources/list/deviceListQuery';
import type {SavedView} from '@/components/resources/list/savedViews';
import {useDeviceList} from '@/components/resources/list/useDeviceList';
import RowActionsMenu from '@/components/tables/RowActionsMenu.vue';
import {useCapabilitiesStore} from '@/stores/capabilitiesStore';
import {useResourceDevicesStore} from '@/stores/resourceDevicesStore';
import {useToast} from '@/utils/toast';

const {t} = useI18n();
const $toast = useToast();
const route = useRoute();
const router = useRouter();
const {narrow} = useBreakpoints();
const resourceDevicesStore = useResourceDevicesStore();
const {page, facets, loading, failed, request, filter, filtered, load, setFilter, setSort, setPage} = useDeviceList();

const showColumns = ref(false);

// The dashboard opens the dialog with ?add=1
const showCreateDialog = ref(route.query.add === '1');
const selected = ref(new Set<string>());
const previewId = ref<string>();
const preview = computed(() => (narrow.value ? undefined : page.value?.items.find(({id}) => id === previewId.value)));
const previewIndex = computed(() => page.value?.items.findIndex(({id}) => id === previewId.value) ?? -1);

function step(by: number) {
  previewId.value = page.value?.items[previewIndex.value + by]?.id ?? previewId.value;
  void nextTick(() => document.querySelector('.slm-devices__row--active')?.scrollIntoView({block: 'nearest'}));
}

const view = computed(() => (route.query.view === 'locations' ? 'locations' : 'list'));
const setView = (value: string) => router.replace({query: value === 'locations' ? {view: value} : {}});

// What is selected has to be visible in the list: another filter starts a new selection
watch(filter, (next, previous) => {
  if (!sameFilter(next, previous)) {
    selected.value = new Set();
  }
});

const applyView = (saved: SavedView) => router.replace({query: queryFromFilter(saved.filter, saved.sort, saved.direction)});

function open(device: DeviceItem) {
  if (narrow.value) {
    router.push(`/resources/instances/${device.id}`);
  } else {
    previewId.value = previewId.value === device.id ? undefined : device.id;
  }
}

const pageActions = computed(() => [
  {key: 'refresh', title: t('devices.refresh'), icon: 'mdi-refresh', onClick: () => {
    void resourceDevicesStore.updateStore();
  }},
  {
    key: 'columns',
    title: t('devices.columns'),
    icon: 'mdi-table-eye',
    hidden: view.value !== 'list',
    onClick: () => {
      showColumns.value = true;
    },
  },
  {
    key: 'profiler',
    title: t('devices.runProfilers'),
    icon: 'mdi-tab-search',
    hidden: resourceDevicesStore.profiler.length === 0,
    onClick: () => {
      ResourceManagementClient.profilerApi.runAllProfilers().then(() => $toast.info(t('devices.profilersStarted'))).catch(logRequestError);
    },
  },
]);

void useCapabilitiesStore().updateStore();
</script>

<style lang="scss">
.slm-devices-main { display: grid; gap: 12px; align-content: start; grid-template-columns: minmax(0, 1fr); }
</style>
