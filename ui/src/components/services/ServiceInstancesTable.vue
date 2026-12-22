<template>
  <v-card>
    <div class="service-filters">
      <v-text-field
        v-model="filter.text"
        class="service-filters__search"
        :label="t('services.search')"
        prepend-inner-icon="mdi-magnify"
        density="compact"
        clearable
        hide-details
      />
      <v-select
        v-model="filter.versionId"
        class="service-filters__version"
        :items="versionItems"
        :label="t('services.version')"
        density="compact"
        clearable
        hide-details
      />
      <v-btn
        :color="filter.updateAvailable ? 'secondary' : undefined"
        prepend-icon="mdi-arrow-up-circle-outline"
        :aria-pressed="filter.updateAvailable"
        @click="filter.updateAvailable = !filter.updateAvailable"
      >
        {{ t('services.updateCount', {n: updateCount}) }}
      </v-btn>
      <v-btn
        :color="grouped ? 'secondary' : undefined"
        prepend-icon="mdi-group"
        :aria-pressed="grouped"
        @click="toggleGroups"
      >
        {{ t('services.groupBy') }}
      </v-btn>
      <v-spacer />
      <v-btn
        v-if="selectedIds.length > 0"
        color="primary"
        prepend-icon="mdi-update"
        :disabled="rolloutOfferingId === undefined"
        @click="rolloutDialog = true"
      >
        {{ t('ServiceRollouts.bulkAction', {n: selectedIds.length}) }}
      </v-btn>
    </div>
    <p
      v-if="selectedIds.length > 0 && rolloutOfferingId === undefined"
      class="px-4 pb-3 text-muted"
    >
      {{ t('ServiceRollouts.bulkActionHint') }}
    </p>

    <v-data-table
      id="table-service-instances"
      v-model="selectedRows"
      class="slm-stack"
      :headers="headers"
      :items="rows"
      :items-per-page="25"
      :loading="loading"
      :no-data-text="t('services.noMatch')"
      item-value="rowId"
      show-select
      :row-props="rowProps"
      :group-by="grouped ? [{key: 'groupName', order: 'asc'}] : []"
      @click:row="(_event: unknown, row: { item: ServiceRow }) => emit('service-instance-clicked', row.item.instance)"
    >
      <template #group-header="{ item, columns, toggleGroup, isGroupOpen }">
        <tr>
          <td :colspan="columns.length">
            <v-btn
              :icon="isGroupOpen(item) ? '$expand' : '$next'"
              size="small"
              variant="text"
              :aria-label="String(item.value)"
              @click="toggleGroup(item)"
            />
            <strong>{{ item.value }}</strong>
          </td>
        </tr>
      </template>

      <template #item.name="{ item }">
        <div class="service-name">
          <strong>{{ item.name }}</strong>
          <span class="text-muted">{{ item.version }}</span>
          <base-status-chip
            v-if="item.updateAvailable"
            tone="info"
            icon="mdi-arrow-up-circle-outline"
            :text="t('services.update')"
          />
          <base-status-chip
            v-if="waitingJob(item)"
            tone="warning"
            icon="mdi-calendar-clock"
            :text="`${t(`ProductionWindows.JobTypes.${waitingJob(item)?.type}`)}: ${t('ProductionWindows.Jobs.Waiting')}`"
          />
          <base-status-chip
            v-if="item.instance.markedForDelete"
            icon="mdi-delete-clock-outline"
            :text="t('services.deleting')"
          />
        </div>
        <span
          class="mono text-muted"
          :title="item.instance.id"
        >{{ item.instance.id?.substring(0, 8) }}</span>
      </template>

      <template #item.target="{ item }">
        <TargetLabel :resource-id="item.instance.resourceId" />
      </template>

      <template #item.ports="{ item }">
        <ServicePortLinks :instance="item.instance" />
      </template>

      <template #item.tags="{ item }">
        <v-chip
          v-for="tag in item.instance.tags"
          :key="tag"
          class="mr-1"
        >
          {{ tag }}
        </v-chip>
      </template>

      <template #item.actions="{ item }">
        <RowActionsMenu
          :items="actions(item)"
          :tooltip="t('services.actions')"
        />
      </template>
    </v-data-table>

    <ServiceInstanceDeleteDialog
      :service="serviceToDelete?.instance"
      :name="serviceToDelete ? rowName(serviceToDelete) : ''"
      :show="serviceToDelete !== null"
      :dependency-warnings="deleteWarnings"
      @canceled="serviceToDelete = null"
      @confirmed="onDeleteConfirmed"
    />

    <ServiceRolloutDialog
      v-if="rolloutOfferingId !== undefined"
      :show="rolloutDialog"
      :service-offering-id="rolloutOfferingId"
      :service-instance-ids="selectedIds"
      @closed="rolloutDialog = false"
    />

    <ConfirmDialog
      :show="versionChange !== null"
      :title="t('services.changeVersion.title')"
      :confirm-button-label="t('services.changeVersion.confirm')"
      :cancel-button-label="t('services.cancel')"
      width="480"
      @canceled="versionChange = null"
      @confirmed="onVersionChangeConfirmed"
    >
      <template #content>
        <p v-if="versionChange">
          {{ t('services.changeVersion.text', {
            name: rowName(versionChange.row), from: versionChange.row.version, to: versionChange.target.version,
          }) }}
        </p>
        <DependencyWarnings :warnings="versionWarnings" />
      </template>
    </ConfirmDialog>

    <ChangeRequestProposalDialog
      :show="proposal !== null"
      :draft="proposal?.draft"
      :reason="proposal?.reason"
      @canceled="proposal = null"
      @submitted="proposal = null"
    />
  </v-card>
</template>

<script setup lang="ts">
import {computed, reactive, ref} from "vue";
import {useI18n} from "vue-i18n";
import {useToast} from "@/utils/toast";
import logRequestError from "@/api/restApiHelper";
import ServiceManagementClient from "@/api/service-management/service-management-client";
import type {ChangeRequestCreateRequest, ServiceInstance} from "@/api/service-management/client";
import ConfirmDialog from "@/components/base/ConfirmDialog.vue";
import RowActionsMenu from "@/components/tables/RowActionsMenu.vue";
import type {RowAction} from "@/components/tables/rowActions";
import ChangeRequestProposalDialog from "@/components/change_requests/ChangeRequestProposalDialog.vue";
import ServiceRolloutDialog from "@/components/service_rollouts/ServiceRolloutDialog.vue";
import {commonServiceOfferingId} from "@/components/service_rollouts/serviceRollouts";
import DependencyWarnings from "@/components/services/DependencyWarnings.vue";
import ServiceInstanceDeleteDialog from "@/components/services/ServiceInstanceDeleteDialog.vue";
import ServicePortLinks from "@/components/services/ServicePortLinks.vue";
import TargetLabel from "@/components/services/TargetLabel.vue";
import {
  filterServices,
  groupServices,
  offeringVersion,
  type ServiceFilter,
  type ServiceRow,
  type VersionChange,
  versionChanges,
} from "@/components/services/serviceInstances";
import {useTargetNames} from "@/components/services/useTargetNames";
import {useGatedJobsStore} from "@/stores/gatedJobsStore";
import {useServiceInstancesStore} from "@/stores/serviceInstancesStore";
import {useServiceOfferingsStore} from "@/stores/serviceOfferingsStore";
import {errorMessage, isChangeRequestRequired} from "@/utils/changeRequests";
import {isWaitingForProductionWindow} from "@/utils/gatedJob";
import {removalDependencyWarnings, versionChangeDependencyWarnings} from "@/utils/offeringDependencies";

defineProps<{ loading?: boolean }>();
const emit = defineEmits<{ (e: 'service-instance-clicked', instance: ServiceInstance): void }>();

const {t} = useI18n();
const $toast = useToast();
const instancesStore = useServiceInstancesStore();
const offeringsStore = useServiceOfferingsStore();
const gatedJobsStore = useGatedJobsStore();
const {targetName} = useTargetNames();
const api = ServiceManagementClient.serviceInstancesApi;

const filter = reactive<ServiceFilter>({text: '', versionId: null, updateAvailable: false});
const grouped = ref(false);
const selectedRows = ref<string[]>([]);
const rolloutDialog = ref(false);
const serviceToDelete = ref<ServiceRow | null>(null);
const deleteWarnings = ref<string[]>([]);
const versionChange = ref<{ row: ServiceRow, target: VersionChange } | null>(null);
const versionWarnings = ref<string[]>([]);
/** Set when change control rejects an update or undeploy: offers to submit it as a change request. */
const proposal = ref<{ draft: ChangeRequestCreateRequest, reason: string | null } | null>(null);

const services = computed<ServiceRow[]>(() => instancesStore.services.map(instance => {
  const offering = offeringsStore.serviceOfferingById(instance.serviceOfferingId);
  return {
    rowId: instance.id!,
    instance,
    name: offering?.name ?? instance.metaData?.service_name ?? instance.id!,
    version: offeringVersion(offering, instance.serviceOfferingVersionId)?.version ?? '',
    target: targetName(instance.resourceId),
    updateAvailable: changesOf(instance).some(change => change.newer),
  };
}));

const filtered = computed(() => filterServices(services.value, filter));
const rows = computed(() => grouped.value
  ? groupServices(filtered.value, id => instancesStore.serviceInstanceGroupById(id)?.name, t('services.noGroup'))
  : filtered.value);
const updateCount = computed(() => services.value.filter(row => row.updateAvailable).length);

const versionItems = computed(() => {
  const items = new Map<string, { title: string, count: number }>();
  services.value.forEach(row => {
    const id = row.instance.serviceOfferingVersionId;
    if (id) {
      items.set(id, {title: `${row.name} ${row.version}`, count: (items.get(id)?.count ?? 0) + 1});
    }
  });
  return [...items].map(([value, item]) => ({value, title: `${item.title} (${item.count})`}))
    .sort((a, b) => a.title.localeCompare(b.title));
});

/** Selected instances that are shown; a filter must not leave invisible ones in the selection. */
const selectedInstances = computed(() => {
  const chosen = new Set(selectedRows.value);
  return [...new Map(rows.value.filter(row => chosen.has(row.rowId)).map(row => [row.instance.id!, row.instance])).values()];
});
const selectedIds = computed(() => selectedInstances.value.map(instance => instance.id!));
/** Offering of the selected instances for a rollout; undefined if none or instances of several are selected. */
const rolloutOfferingId = computed(() => commonServiceOfferingId(selectedInstances.value));

const headers = computed(() => [
  column('name'),
  column('target'),
  column('ports', false),
  column('tags', false),
  {title: '', key: 'actions', sortable: false, align: 'end' as const},
]);

function column(key: string, sortable = true) {
  const title = t(`services.column.${key}`);
  return {title, key, sortable, cellProps: {'data-label': key === 'name' ? undefined : title}};
}

function rowProps({item}: { item: ServiceRow }) {
  return {class: item.instance.markedForDelete ? 'service-row text-muted' : 'service-row'};
}

function changesOf(instance: ServiceInstance): VersionChange[] {
  return versionChanges(offeringsStore.serviceOfferingById(instance.serviceOfferingId), instance.serviceOfferingVersionId);
}

const rowName = (row: ServiceRow) => t('services.nameOnTarget', {name: row.name, target: row.target});
const waitingJob = (row: ServiceRow) => gatedJobsStore.waitingJobOfServiceInstance(row.instance.id);

function toggleGroups() {
  grouped.value = !grouped.value;
  selectedRows.value = [];
}

function actions(row: ServiceRow): RowAction[] {
  const changes = changesOf(row.instance);
  return [
    {key: 'details', title: t('services.details'), icon: 'mdi-information-outline',
      onClick: () => emit('service-instance-clicked', row.instance)},
    {
      key: 'change-version', title: t('services.changeVersion.action'), icon: 'mdi-upload', disabled: changes.length === 0,
      children: [
        {key: 'versions', header: true, title: t('services.changeVersion.available')},
        ...changes.map(change => ({
          key: change.versionId,
          title: change.version,
          icon: change.newer ? 'mdi-upload' : 'mdi-download',
          color: change.newer ? 'success' : 'warning',
          onClick: () => onVersionChange(row, change),
        })),
      ],
    },
    {key: 'delete', title: t('services.delete.confirm'), icon: 'mdi-delete-outline', color: 'error',
      disabled: row.instance.markedForDelete, onClick: () => onDelete(row)},
  ];
}

function onDelete(row: ServiceRow) {
  serviceToDelete.value = row;
  deleteWarnings.value = [];
  removalDependencyWarnings(api, row.instance.id!).then(warnings => {
    if (serviceToDelete.value?.instance.id === row.instance.id) {
      deleteWarnings.value = warnings;
    }
  });
}

function onVersionChange(row: ServiceRow, target: VersionChange) {
  versionChange.value = {row, target};
  versionWarnings.value = [];
  versionChangeDependencyWarnings(api, row.instance.id!, target.versionId).then(warnings => {
    if (versionChange.value?.target.versionId === target.versionId && versionChange.value.row.instance.id === row.instance.id) {
      versionWarnings.value = warnings;
    }
  });
}

/** True if the job waits for the production window: the instance stays as it is until the window opens. */
function noticeWaiting(response: { status?: number }): boolean {
  if (!isWaitingForProductionWindow(response)) {
    return false;
  }
  $toast.info(t('ProductionWindows.Notice.Waiting'));
  gatedJobsStore.getWaitingJobs();
  return true;
}

function onRejected(error: unknown, draft: ChangeRequestCreateRequest, message: string) {
  if (isChangeRequestRequired(error)) {
    proposal.value = {draft, reason: errorMessage(error)};
  } else {
    logRequestError(error);
    $toast.error(errorMessage(error) ?? message);
  }
}

function onDeleteConfirmed() {
  const row = serviceToDelete.value!;
  serviceToDelete.value = null;
  api.deleteServiceInstance(row.instance.id!).then(response => {
    if (!noticeWaiting(response)) {
      instancesStore.setServiceMarkedForDelete(row.instance);
      instancesStore.updateStore();
      $toast.info(t('services.delete.started'));
    }
  }).catch(error => onRejected(error, {
    action: 'UNDEPLOY',
    title: t('services.delete.proposal', {name: rowName(row)}),
    targetServiceInstanceId: row.instance.id,
  }, t('services.delete.failed')));
}

function onVersionChangeConfirmed() {
  const {row, target} = versionChange.value!;
  versionChange.value = null;
  api.updateServiceInstanceToVersion(row.instance.id!, target.versionId).then(response => {
    if (!noticeWaiting(response)) {
      $toast.info(t('services.changeVersion.started'));
    }
  }).catch(error => onRejected(error, {
    action: 'UPDATE',
    title: t('services.changeVersion.proposal', {name: rowName(row), version: target.version}),
    targetServiceInstanceId: row.instance.id,
    toVersionId: target.versionId,
  }, t('services.changeVersion.failed')));
}
</script>

<style scoped lang="scss">
.service-filters {
  display: flex;
  flex-wrap: wrap;
  gap: 10px;
  align-items: center;
  padding: 16px;

  &__search { flex: 2 1 240px; max-width: 420px; }
  &__version { flex: 1 1 200px; max-width: 300px; }
}

.service-name {
  display: flex;
  flex-wrap: wrap;
  gap: 4px 8px;
  align-items: center;
}

:deep(.service-row) { cursor: pointer; }
</style>
