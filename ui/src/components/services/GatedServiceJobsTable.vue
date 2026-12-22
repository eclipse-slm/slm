<template>
  <base-material-card
    v-if="jobs.length > 0"
    :title="t(`${prefix}.Jobs.Title`)"
  >
    <v-data-table
      id="table-gated-service-jobs"
      class="slm-stack"
      :headers="headers"
      :items="jobs"
      item-value="id"
      :hide-default-footer="jobs.length <= 10"
    >
      <template #item.type="{ item }">
        <base-status-chip
          tone="info"
          icon="mdi-calendar-clock"
          :text="t(`${prefix}.JobTypes.${item.type}`)"
        />
      </template>
      <template #item.target="{ item }">
        <div>{{ offeringText(item) }}</div>
        <div class="mono text-muted">
          {{ item.serviceInstanceId ?? t(`${prefix}.Jobs.NewInstance`) }}
        </div>
      </template>
      <template #item.resource="{ item }">
        <TargetLabel :resource-id="item.resourceId" />
      </template>
      <template #item.nextWindowStart="{ item }">
        {{ formatDateTime(item.nextWindowStart) }}
      </template>
      <template #item.deadline="{ item }">
        {{ formatDateTime(item.deadline) }}
      </template>
      <template #item.actions="{ item }">
        <v-btn
          icon="mdi-cancel"
          variant="text"
          size="small"
          color="error"
          :title="t(`${prefix}.Jobs.Cancel`)"
          :aria-label="t(`${prefix}.Jobs.Cancel`)"
          @click="jobToCancel = item"
        />
      </template>
    </v-data-table>

    <ConfirmDialog
      :show="jobToCancel !== null"
      attention
      :title="t(`${prefix}.Jobs.CancelTitle`)"
      :text="t(`${prefix}.Jobs.CancelText`, { type: jobToCancel ? t(`${prefix}.JobTypes.${jobToCancel.type}`) : '' })"
      :confirm-button-label="t(`${prefix}.Jobs.Cancel`)"
      :cancel-button-label="t(`${prefix}.Form.Cancel`)"
      :confirm-loading="cancelling"
      @canceled="jobToCancel = null"
      @confirmed="onCancelConfirmed"
    />
  </base-material-card>
</template>

<script setup lang="ts">
import { computed, ref } from 'vue';
import { useI18n } from 'vue-i18n';
import { useToast } from '@/utils/toast';
import logRequestError from '@/api/restApiHelper';
import type { GatedServiceJob } from '@/api/service-management/client';
import ConfirmDialog from '@/components/base/ConfirmDialog.vue';
import TargetLabel from '@/components/services/TargetLabel.vue';
import { offeringVersion } from '@/components/services/serviceInstances';
import { formatDateTime } from '@/utils/dateUtils';
import { useGatedJobsStore } from '@/stores/gatedJobsStore';
import { useServiceOfferingsStore } from '@/stores/serviceOfferingsStore';

/** Service jobs that wait for a production window, also deployments that have no instance yet. */
const { t } = useI18n();
const $toast = useToast();
const gatedJobsStore = useGatedJobsStore();
const serviceOfferingsStore = useServiceOfferingsStore();
const prefix = 'ProductionWindows';

const jobToCancel = ref<GatedServiceJob | null>(null);
const cancelling = ref(false);

const jobs = computed(() => gatedJobsStore.waitingJobs);

const headers = computed(() => [
  column('type', 'Type'),
  column('target', 'Target', false),
  column('resource', 'Resource', false),
  column('reason', 'Reason'),
  column('lastEvaluation', 'LastEvaluation', false),
  column('nextWindowStart', 'NextWindowStart'),
  column('deadline', 'Deadline'),
  { title: '', key: 'actions', sortable: false, align: 'end' as const },
]);

function column(key: string, text: string, sortable = true) {
  const title = t(`${prefix}.Jobs.Columns.${text}`);
  return { title, key, sortable, cellProps: { 'data-label': title } };
}

function offeringText(job: GatedServiceJob) {
  const offering = serviceOfferingsStore.serviceOfferingById(job.serviceOfferingId);
  if (!offering) {
    return job.serviceOfferingId ?? '–';
  }
  const version = offeringVersion(offering, job.serviceOfferingVersionId)?.version;
  return version ? `${offering.name} ${version}` : offering.name;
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
