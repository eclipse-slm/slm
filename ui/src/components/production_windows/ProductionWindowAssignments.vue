<template>
  <div>
    <v-row
      class="align-center ma-2"
    >
      <v-col
        cols="12"
        md="6"
      >
        <v-autocomplete
          v-model="selectedResourceIds"
          :items="targetItems"
          :label="t(`${prefix}.Assignments.Resources`)"
          multiple
          chips
          closable-chips
          hide-details
        />
      </v-col>
      <v-col
        cols="12"
        md="4"
      >
        <v-select
          v-model="selectedProfileId"
          :items="profileItems"
          :label="t(`${prefix}.Assignments.Profile`)"
          hide-details
        />
      </v-col>
      <v-col
        cols="12"
        md="2"
      >
        <v-btn
          color="primary"
          :disabled="selectedResourceIds.length === 0 || !selectedProfileId"
          :loading="assigning"
          block
          @click="onAssign"
        >
          {{ t(`${prefix}.Assignments.Assign`) }}
        </v-btn>
      </v-col>
    </v-row>

    <v-alert
      v-if="rows.length === 0"
      variant="outlined"
      type="info"
      class="ma-4"
    >
      {{ t(`${prefix}.Assignments.None`) }}
    </v-alert>

    <v-data-table
      v-else
      :headers="headers"
      :items="rows"
      item-value="resourceId"
    >
      <template #item.state="{ item }">
        <v-chip
          size="small"
          :color="stateColor(item.state)"
        >
          {{ stateText(item.state) }}
        </v-chip>
      </template>
      <template #item.openUntil="{ item }">
        {{ formatDateTime(item.state?.openUntil) }}
      </template>
      <template #item.nextWindowStart="{ item }">
        {{ formatDateTime(item.state?.nextWindowStart) }}
      </template>
      <template #item.detail="{ item }">
        <span class="text-body-small">{{ item.state?.detail ?? '' }}</span>
      </template>
      <template #item.actions="{ item }">
        <v-btn
          icon="mdi-refresh"
          variant="text"
          size="small"
          :title="t(`${prefix}.Assignments.Refresh`)"
          @click="store.getState(item.resourceId)"
        />
        <v-btn
          icon="mdi-link-off"
          variant="text"
          size="small"
          color="error"
          :title="t(`${prefix}.Assignments.Remove`)"
          @click="onRemove(item.resourceId)"
        />
      </template>
    </v-data-table>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, ref } from 'vue';
import { useI18n } from 'vue-i18n';
import { useToast } from 'vue-toast-notification';
import logRequestError from '@/api/restApiHelper';
import { formatDateTime } from '@/utils/dateUtils';
import { useProductionWindowsStore } from '@/stores/productionWindowsStore';
import type { WindowState } from '@/stores/productionWindowsStore';
import { useResourceDevicesStore } from '@/stores/resourceDevicesStore';
import { useResourceClustersStore } from '@/stores/resourceClustersStore';

const { t } = useI18n();
const $toast = useToast();
const store = useProductionWindowsStore();
const resourceDevicesStore = useResourceDevicesStore();
const resourceClustersStore = useResourceClustersStore();
const prefix = 'ProductionWindows';

const selectedResourceIds = ref<string[]>([]);
const selectedProfileId = ref<string | null>(null);
const assigning = ref(false);

/** Devices and clusters: both can be the target of a service job. */
const targetItems = computed(() => [
  ...(resourceDevicesStore.resources ?? [])
    .filter(resource => !!resource.id)
    .map(resource => ({ value: resource.id as string, title: resource.hostname || resource.id as string })),
  ...(resourceClustersStore.clusters ?? [])
    .filter(cluster => !!cluster.id)
    .map(cluster => ({ value: cluster.id as string, title: cluster.name || cluster.id as string })),
]);

const profileItems = computed(() => store.profiles.map(profile => ({ value: profile.id, title: profile.name })));

function resourceName(resourceId: string) {
  return targetItems.value.find(item => item.value === resourceId)?.title ?? resourceId;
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
  { title: t(`${prefix}.Assignments.Columns.Actions`), key: 'actions', sortable: false, align: 'center' as const },
]);

function stateText(state: WindowState | undefined) {
  if (state === undefined) return t(`${prefix}.Assignments.Unknown`);
  if (state === null) return t(`${prefix}.Assignments.NoWindow`);
  return t(state.open ? `${prefix}.Assignments.Open` : `${prefix}.Assignments.Closed`);
}

function stateColor(state: WindowState | undefined) {
  if (!state) return 'grey';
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
    selectedResourceIds.value = [];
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
  // The admin page does not load the resources otherwise
  resourceDevicesStore.getResourcesFromBackend();
  resourceClustersStore.getCluster();
});
</script>
