<template>
  <base-material-card v-if="jobs.length > 0">
    <template #heading>
      <overview-heading :text="t(`${prefix}.Jobs.ResourceTitle`)" />
    </template>

    <v-data-table
      id="table-gated-resource-jobs"
      class="slm-stack"
      :cell-props="stackedCells"
      :hide-default-footer="jobs.length <= 10"
      :headers="headers"
      :items="jobs"
      item-value="id"
      density="compact"
    >
      <template #item.kind="{ item }">
        <v-icon
          :icon="isAwaitingApproval(item) ? 'mdi-account-clock-outline' : 'mdi-calendar-clock'"
          :color="gatedJobStateColor(item.state)"
          size="18"
          class="mr-1"
        />
        {{ t(`${prefix}.JobTypes.${item.kind}`) }}
      </template>
      <template #item.resource="{ item }">
        {{ resourcesText(item) }}
      </template>
      <template #item.lastEvaluation="{ item }">
        <span class="text-body-small">{{ item.lastEvaluation ?? '' }}</span>
      </template>
      <template #item.nextWindowStart="{ item }">
        {{ formatDateTime(item.nextWindowStart) }}
      </template>
      <template #item.deadline="{ item }">
        {{ formatDateTime(item.deadline) }}
      </template>
      <template #item.actions="{ item }">
        <v-btn
          v-if="isAwaitingApproval(item) && item.requestedBy === userStore.userId"
          icon="mdi-file-sign"
          variant="text"
          size="small"
          :title="t(`${prefix}.Approval.ChangeRequest`)"
          @click="gatedJobsStore.propose(item)"
        />
        <v-btn
          icon="mdi-cancel"
          variant="text"
          size="small"
          color="error"
          :title="t(`${prefix}.Jobs.Cancel`)"
          @click="jobToCancel = item"
        />
      </template>
    </v-data-table>

    <ConfirmDialog
      :show="jobToCancel !== null"
      attention
      :title="t(`${prefix}.Jobs.CancelTitle`)"
      :text="t(`${prefix}.Jobs.CancelText`, { type: jobToCancel ? t(`${prefix}.JobTypes.${jobToCancel.kind}`) : '' })"
      :confirm-button-label="t(`${prefix}.Jobs.Cancel`)"
      :cancel-button-label="t(`${prefix}.Form.Cancel`)"
      :confirm-loading="cancelling"
      @canceled="jobToCancel = null"
      @confirmed="onCancelConfirmed"
    />
  </base-material-card>
</template>

<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref } from 'vue';
import { useI18n } from 'vue-i18n';
import { useToast } from '@/utils/toast';
import logRequestError from '@/api/restApiHelper';
import type { GatedResourceJob } from '@/api/resource-management/client';
import ConfirmDialog from '@/components/base/ConfirmDialog.vue';
import OverviewHeading from '@/components/base/OverviewHeading.vue';
import { formatDateTime } from '@/utils/dateUtils';
import { stackedCells } from '@/utils/stackedCells';
import { gatedJobStateColor } from '@/utils/gatedJob';
import { isAwaitingApproval } from '@/utils/resourceJobProposal';
import { useUserStore } from '@/stores/userStore';
import { useGatedResourceJobsStore } from '@/stores/gatedResourceJobsStore';
import { useDeviceNamesStore } from '@/stores/deviceNamesStore';
import { useResourceClustersStore } from '@/stores/resourceClustersStore';

const { t } = useI18n();
const $toast = useToast();
const gatedJobsStore = useGatedResourceJobsStore();
const deviceNamesStore = useDeviceNamesStore();
const userStore = useUserStore();
const resourceClustersStore = useResourceClustersStore();
const prefix = 'ProductionWindows';

const jobToCancel = ref<GatedResourceJob | null>(null);
const cancelling = ref(false);

const jobs = computed(() => gatedJobsStore.waitingJobs);

const headers = computed(() => [
  { title: t(`${prefix}.Jobs.Columns.Type`), key: 'kind' },
  { title: t(`${prefix}.Jobs.Columns.Resource`), key: 'resource', sortable: false },
  { title: t(`${prefix}.Jobs.Columns.LastEvaluation`), key: 'lastEvaluation', sortable: false },
  { title: t(`${prefix}.Jobs.Columns.NextWindowStart`), key: 'nextWindowStart' },
  { title: t(`${prefix}.Jobs.Columns.Deadline`), key: 'deadline' },
  { title: '', key: 'actions', sortable: false, align: 'end' as const },
]);

onMounted(() => gatedJobsStore.startPolling());
onUnmounted(() => gatedJobsStore.stopPolling());

function resourcesText(job: GatedResourceJob) {
  return (job.resourceIds ?? []).map(id => resourceClustersStore.clusterById(id)?.name
    ?? deviceNamesStore.nameOf(id)
    ?? id).join(', ') || '-';
}

async function onCancelConfirmed() {
  const job = jobToCancel.value;
  if (!job?.id) {
    return;
  }
  cancelling.value = true;
  try {
    await gatedJobsStore.cancel(job.id);
    $toast.info(t(`${prefix}.Jobs.Cancelled`));
  } catch (e) {
    logRequestError(e);
    $toast.error(t(`${prefix}.Jobs.CancelFailed`));
  } finally {
    cancelling.value = false;
    jobToCancel.value = null;
  }
}
</script>
