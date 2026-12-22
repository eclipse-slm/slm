<template>
  <base-material-card :title="$t('admin.windows.assignTitle')">
    <div class="window-form">
      <DeviceSelect
        v-model="selectedDeviceIds"
        multiple
        :label="$t('admin.windows.devices')"
        hide-details
      />
      <v-select
        v-if="clusterItems.length > 0"
        v-model="selectedClusterIds"
        :items="clusterItems"
        :label="$t('admin.windows.clusters')"
        multiple
        chips
        closable-chips
        hide-details
      />
      <v-select
        v-model="selectedProfileId"
        :items="profileItems"
        :label="t(`${prefix}.Assignments.Profile`)"
        hide-details
      />
      <v-btn
        color="primary"
        :disabled="selectedResourceIds.length === 0 || !selectedProfileId"
        :loading="assigning"
        @click="onAssign"
      >
        {{ t(`${prefix}.Assignments.Assign`) }}
      </v-btn>
    </div>
  </base-material-card>

  <base-empty-state
    v-if="rows.length === 0"
    icon="mdi-calendar-clock"
    :title="t(`${prefix}.Assignments.None`)"
  />
  <base-material-card v-else>
    <v-data-table
      class="slm-stack"
      :headers="headers"
      :items="rows"
      :items-per-page="25"
      :hide-default-footer="rows.length <= 25"
      :cell-props="stackedCells"
      item-value="resourceId"
    >
      <template #item.state="{ item }">
        <base-status-chip
          :tone="stateTone(item.state)"
          :text="stateText(item.state)"
          :icon="item.state ? undefined : 'mdi-minus'"
        />
      </template>
      <template #item.openUntil="{ item }">
        {{ formatDateTime(item.state?.openUntil) || '–' }}
      </template>
      <template #item.nextWindowStart="{ item }">
        {{ formatDateTime(item.state?.nextWindowStart) || '–' }}
      </template>
      <template #item.detail="{ item }">
        {{ item.state?.detail || '–' }}
      </template>
      <template #item.actions="{ item }">
        <RowActionsMenu
          :items="[
            { key: 'refresh', title: t(`${prefix}.Assignments.Refresh`), icon: 'mdi-refresh', onClick: () => store.getState(item.resourceId) },
            { key: 'remove', title: t(`${prefix}.Assignments.Remove`), icon: 'mdi-link-off', color: 'error', onClick: () => onRemove(item.resourceId) },
          ]"
        />
      </template>
    </v-data-table>
  </base-material-card>
</template>

<script setup lang="ts">
import { computed, onMounted, ref } from 'vue';
import { useI18n } from 'vue-i18n';
import { stackedCells } from '@/utils/stackedCells';
import { useToast } from '@/utils/toast';
import logRequestError from '@/api/restApiHelper';
import { formatDateTime } from '@/utils/dateUtils';
import { useProductionWindowsStore } from '@/stores/productionWindowsStore';
import type { WindowState } from '@/stores/productionWindowsStore';
import RowActionsMenu from '@/components/tables/RowActionsMenu.vue';
import DeviceSelect from '@/components/resources/DeviceSelect.vue';
import { useDeviceNamesStore } from '@/stores/deviceNamesStore';
import { useResourceClustersStore } from '@/stores/resourceClustersStore';

const { t } = useI18n();
const $toast = useToast();
const store = useProductionWindowsStore();
const deviceNamesStore = useDeviceNamesStore();
const resourceClustersStore = useResourceClustersStore();
const prefix = 'ProductionWindows';

const selectedDeviceIds = ref<string[]>([]);
const selectedClusterIds = ref<string[]>([]);
const selectedResourceIds = computed(() => [...selectedDeviceIds.value, ...selectedClusterIds.value]);
const selectedProfileId = ref<string | null>(null);
const assigning = ref(false);

const clusterItems = computed(() => (resourceClustersStore.clusters ?? [])
  .filter(cluster => !!cluster.id)
  .map(cluster => ({ value: cluster.id as string, title: cluster.name || cluster.id as string })));

const profileItems = computed(() => store.profiles.map(profile => ({ value: profile.id, title: profile.name })));

function resourceName(resourceId: string) {
  return clusterItems.value.find(item => item.value === resourceId)?.title ?? deviceNamesStore.nameOf(resourceId) ?? resourceId;
}

const rows = computed(() => store.assignments
  .filter(assignment => !!assignment.resourceId)
  .map(assignment => ({
    resourceId: assignment.resourceId as string,
    resource: resourceName(assignment.resourceId as string),
    profile: store.profileById(assignment.profileId)?.name ?? assignment.profileId ?? '',
    state: store.states[assignment.resourceId as string],
  })));

const headers = computed(() => [
  { title: t(`${prefix}.Assignments.Columns.Resource`), key: 'resource' },
  { title: t(`${prefix}.Assignments.Columns.Profile`), key: 'profile' },
  { title: t(`${prefix}.Assignments.Columns.State`), key: 'state', sortable: false },
  { title: t(`${prefix}.Assignments.Columns.OpenUntil`), key: 'openUntil', sortable: false },
  { title: t(`${prefix}.Assignments.Columns.NextWindowStart`), key: 'nextWindowStart', sortable: false },
  { title: t(`${prefix}.Assignments.Columns.Detail`), key: 'detail', sortable: false },
  { title: '', key: 'actions', sortable: false, align: 'end' as const },
]);

function stateText(state: WindowState | undefined) {
  if (state === undefined) return t('admin.windows.unknown');
  if (state === null) return t('admin.windows.none');
  return t(state.open ? 'admin.windows.open' : 'admin.windows.closed');
}

function stateTone(state: WindowState | undefined) {
  if (!state) return 'neutral';
  return state.open ? 'success' : 'warning';
}

async function onAssign() {
  if (!selectedProfileId.value || selectedResourceIds.value.length === 0) {
    return;
  }
  assigning.value = true;
  try {
    await store.assign(selectedResourceIds.value, selectedProfileId.value);
    $toast.success(t(`${prefix}.Assignments.Assigned`));
    selectedDeviceIds.value = [];
    selectedClusterIds.value = [];
  } catch (e) {
    logRequestError(e);
    $toast.error(t(`${prefix}.Assignments.AssignFailed`));
  } finally {
    assigning.value = false;
  }
}

async function onRemove(resourceId: string) {
  try {
    await store.unassign(resourceId);
    $toast.success(t(`${prefix}.Assignments.Removed`));
  } catch (e) {
    logRequestError(e);
    $toast.error(t(`${prefix}.Assignments.RemoveFailed`));
  }
}

onMounted(() => {
  resourceClustersStore.getCluster();
});
</script>

<style scoped>
.window-form {
  display: grid;
  gap: 14px;
  align-items: center;
  grid-template-columns: repeat(auto-fit, minmax(min(220px, 100%), 1fr));
}
</style>
