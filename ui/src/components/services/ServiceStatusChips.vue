<template>
  <base-status-chip
    v-if="row.updateAvailable"
    tone="info"
    icon="mdi-arrow-up-circle-outline"
    :text="t('services.update')"
  />
  <base-status-chip
    v-if="waitingJob"
    tone="warning"
    icon="mdi-calendar-clock"
    :text="`${t(`ProductionWindows.JobTypes.${waitingJob?.type}`)}: ${t('ProductionWindows.Jobs.Waiting')}`"
  />
  <base-status-chip
    v-if="row.instance.markedForDelete"
    icon="mdi-delete-clock-outline"
    :text="t('services.deleting')"
  />
</template>

<script setup lang="ts">
/** What is going on with a service: an update is available, a job waits for the production window, it is being removed. */
import {computed} from "vue";
import {useI18n} from "vue-i18n";
import type {ServiceRow} from "@/components/services/serviceInstances";
import {useGatedJobsStore} from "@/stores/gatedJobsStore";

const props = defineProps<{ row: ServiceRow }>();

const {t} = useI18n();
const gatedJobsStore = useGatedJobsStore();
const waitingJob = computed(() => gatedJobsStore.waitingJobOfServiceInstance(props.row.instance.id));
</script>
