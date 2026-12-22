<script setup lang="ts">
import {computed, ref} from "vue";
import {storeToRefs} from "pinia";
import {useI18n} from "vue-i18n";
import ApiState from "@/api/apiState";
import type {DiscoveryJobDTO} from "@/api/resource-management/client";
import DiscoveryJobDetailsDialog from "@/components/discovery/DiscoveryJobDetailsDialog.vue";
import DiscoveryJobsDeleteDialog from "@/components/discovery/DiscoveryJobsDeleteDialog.vue";
import ScanButton from "@/components/discovery/ScanButton.vue";
import {useDiscoveryStore} from "@/stores/discoveryStore";
import {formatDateTime} from "@/utils/dateUtils";
import {stackedCells} from "@/utils/stackedCells";

const TONES = {CREATED: 'neutral', IN_PROGRESS: 'info', COMPLETED: 'success', FAILED: 'error'} as const;

const {t} = useI18n();
const {discoveryJobs, drivers, apiState} = storeToRefs(useDiscoveryStore());

const selectedIds = ref<string[]>([]);
const showDeleteDialog = ref(false);
const openedJobId = ref<string>();
const sortBy = ref([{key: 'startDate', order: 'desc' as const}]);

const headers = computed(() => [
  {title: t('discovery.scanColumn.start'), key: 'startDate'},
  {title: t('discovery.scanColumn.end'), key: 'finishDate'},
  {title: t('discovery.driver'), key: 'driver', value: driverName},
  {title: t('discovery.scanColumn.state'), key: 'state'},
  {title: t('discovery.scanColumn.devices'), key: 'devices', value: (job: DiscoveryJobDTO) => job.discoveryResult?.length ?? 0},
]);

const isRunning = (job: DiscoveryJobDTO) => job.state === 'CREATED' || job.state === 'IN_PROGRESS';

function driverName(job: DiscoveryJobDTO) {
  return drivers.value.find(driver => driver.instanceId === job.driverId)?.name || job.driverId || '';
}
</script>

<template>
  <base-page-header
    id="discovery"
    :title="t('discovery.scans')"
    :text="t('discovery.scansText')"
  >
    <v-btn
      v-if="selectedIds.length > 0"
      class="text-error"
      prepend-icon="mdi-delete-outline"
      @click="showDeleteDialog = true"
    >
      {{ t('discovery.deleteSelected', {n: selectedIds.length}) }}
    </v-btn>
    <scan-button />
  </base-page-header>

  <base-empty-state
    v-if="discoveryJobs.length === 0 && apiState !== ApiState.LOADING"
    icon="mdi-magnify-scan"
    :title="t('discovery.noScans')"
    :text="t('discovery.emptyText')"
  />
  <v-card v-else>
    <v-data-table
      id="table-discovery-jobs"
      v-model="selectedIds"
      class="slm-stack"
      :headers="headers"
      :items="discoveryJobs"
      :items-per-page="25"
      :cell-props="stackedCells"
      :row-props="{class: 'scan-row'}"
      :loading="apiState === ApiState.INIT || apiState === ApiState.LOADING || apiState === ApiState.UPDATING"
      :sort-by="sortBy"
      show-select
      @click:row="(_event: unknown, row: { item: DiscoveryJobDTO }) => openedJobId = row.item.id"
    >
      <template #item.startDate="{ item }">
        {{ formatDateTime(item.startDate) }}
      </template>
      <template #item.finishDate="{ item }">
        {{ formatDateTime(item.finishDate) }}
      </template>
      <template #item.driver="{ item }">
        <span :title="item.driverId">{{ driverName(item) }}</span>
      </template>
      <template #item.state="{ item }">
        <base-status-chip
          v-if="item.state"
          :tone="TONES[item.state]"
          :live="item.state === 'IN_PROGRESS'"
          :text="t(`discovery.state.${item.state}`)"
        />
      </template>
      <template #item.devices="{ item }">
        {{ isRunning(item) ? '…' : item.discoveryResult?.length ?? 0 }}
      </template>
    </v-data-table>
  </v-card>

  <DiscoveryJobsDeleteDialog
    :show="showDeleteDialog"
    :discovery-job-ids="selectedIds"
    @completed="showDeleteDialog = false; selectedIds = []"
    @canceled="showDeleteDialog = false"
  />
  <DiscoveryJobDetailsDialog
    :show="openedJobId !== undefined"
    :discovery-job-id="openedJobId"
    @canceled="openedJobId = undefined"
  />
</template>

<style scoped>
:deep(.scan-row) { cursor: pointer; }
</style>
