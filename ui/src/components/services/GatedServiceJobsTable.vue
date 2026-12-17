<template>
  <base-material-card v-if="jobs.length > 0">
    <template #heading>
      <overview-heading :text="t(`${prefix}.Jobs.Title`)" />
    </template>

    <v-card-text>
      <v-data-table
        id="table-gated-service-jobs"
        :headers="headers"
        :items="jobs"
        item-value="id"
        density="compact"
      >
        <template #item.type="{ item }">
          <v-chip
            size="small"
            :color="gatedJobStateColor(item.state)"
            prepend-icon="mdi-calendar-clock"
          >
            {{ t(`${prefix}.JobTypes.${item.type}`) }}
          </v-chip>
        </template>
        <template #item.target="{ item }">
          <div>{{ offeringText(item) }}</div>
          <div class="text-body-small text-medium-emphasis">
            {{ item.serviceInstanceId ?? t(`${prefix}.Jobs.NewInstance`) }}
          </div>
        </template>
        <template #item.resource="{ item }">
          {{ resourceText(item.resourceId) }}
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
            icon="mdi-cancel"
            variant="text"
            size="small"
            color="error"
            :title="t(`${prefix}.Jobs.Cancel`)"
            @click="jobToCancel = item"
          />
        </template>
      </v-data-table>
    </v-card-text>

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
import { useToast } from 'vue-toast-notification';
import logRequestError from '@/api/restApiHelper';
import type { GatedServiceJob } from '@/api/service-management/client';
import ConfirmDialog from '@/components/base/ConfirmDialog.vue';
import OverviewHeading from '@/components/base/OverviewHeading.vue';
import { formatDateTime } from '@/utils/dateUtils';
import { gatedJobStateColor } from '@/utils/gatedJob';
import { useGatedJobsStore } from '@/stores/gatedJobsStore';
import { useServiceOfferingsStore } from '@/stores/serviceOfferingsStore';
import { useResourceDevicesStore } from '@/stores/resourceDevicesStore';
import { useResourceClustersStore } from '@/stores/resourceClustersStore';

const { t } = useI18n();
const $toast = useToast();
const gatedJobsStore = useGatedJobsStore();
const serviceOfferingsStore = useServiceOfferingsStore();
const resourceDevicesStore = useResourceDevicesStore();
const resourceClustersStore = useResourceClustersStore();
const prefix = 'ProductionWindows';

const jobToCancel = ref<GatedServiceJob | null>(null);
const cancelling = ref(false);

const jobs = computed(() => gatedJobsStore.waitingJobs);

const headers = computed(() => [
  { title: t(`${prefix}.Jobs.Columns.Type`), key: 'type' },
  { title: t(`${prefix}.Jobs.Columns.Target`), key: 'target', sortable: false },
  { title: t(`${prefix}.Jobs.Columns.Resource`), key: 'resource', sortable: false },
  { title: t(`${prefix}.Jobs.Columns.Reason`), key: 'reason' },
  { title: t(`${prefix}.Jobs.Columns.LastEvaluation`), key: 'lastEvaluation', sortable: false },
  { title: t(`${prefix}.Jobs.Columns.NextWindowStart`), key: 'nextWindowStart' },
  { title: t(`${prefix}.Jobs.Columns.Deadline`), key: 'deadline' },
  { title: t(`${prefix}.Jobs.Columns.Actions`), key: 'actions', sortable: false, align: 'center' as const },
]);

function offeringText(job: GatedServiceJob) {
  const offering = serviceOfferingsStore.serviceOfferingById(job.serviceOfferingId);
  if (!offering) {
    return job.serviceOfferingId ?? '-';
  }
  const version = offering.versions?.find(v => v.id === job.serviceOfferingVersionId)?.version;
  return version ? `${offering.name} (${version})` : offering.name;
}

function resourceText(resourceId?: string | null) {
  if (!resourceId) {
    return '-';
  }
  return resourceDevicesStore.resourceById(resourceId)?.hostname
    ?? resourceClustersStore.clusterById(resourceId)?.name
    ?? resourceId;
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
