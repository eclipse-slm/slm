<template>
  <div
    id="ansible-admin-jobs"
    class="ansible-job-filter"
  >
    <v-select
      v-model="filter.status"
      :items="statusItems"
      :label="t('drawer.section.admin.ansible-service.jobs.filter.status')"
      clearable
      density="compact"
      hide-details
    />
    <DeviceSelect
      v-model="filter.resourceId"
      :label="t('admin.ansible.device')"
      clearable
      density="compact"
      hide-details
    />
    <v-text-field
      v-model="filter.user"
      :label="t('drawer.section.admin.ansible-service.jobs.filter.user')"
      clearable
      density="compact"
      hide-details
    />
    <v-select
      v-model="filter.since"
      :items="sinceItems"
      :label="t('drawer.section.admin.ansible-service.jobs.filter.since')"
      density="compact"
      hide-details
    />
  </div>

  <base-material-card>
    <v-data-table
      v-model:sort-by="sortBy"
      class="slm-stack ansible-jobs"
      :headers="headers"
      :items="store.jobs"
      :items-per-page="50"
      :cell-props="stackedCells"
      :no-data-text="t('drawer.section.admin.ansible-service.jobs.empty')"
      item-value="id"
      hover
      @click:row="(_event: unknown, row: { item: AnsibleJobDTO }) => openJob(row.item.id)"
    >
      <template #item.title="{ item }">
        <b>{{ jobTitle(item) }}</b>
        <div
          class="text-muted ansible-jobs__source"
          :title="item.repo"
        >
          {{ [item.repo?.split('/').pop()?.replace(/\.git$/, ''), item.ref, item.playbook].filter(Boolean).join(' · ') }}
        </div>
      </template>
      <template #item.owner="{ item }">
        <div
          class="mono text-truncate ansible-jobs__owner"
          :title="item.owner"
        >
          {{ item.owner }}
        </div>
      </template>
      <template #item.image="{ item }">
        <span class="mono ansible-jobs__source">{{ item.image }}</span>
      </template>
      <template #item.createdAt="{ item }">
        {{ formatJobDate(item.createdAt, false) }}
      </template>
      <template #item.duration="{ item }">
        {{ formatDuration(jobDurationMs(item, now)) }}
      </template>
      <template #item.status="{ item }">
        <job-status-chip :status="item.status" />
        <div
          v-if="jobCause(item)"
          class="text-muted ansible-jobs__source"
          :title="item.errorMessage"
        >
          {{ t(`jobs.cause.${jobCause(item)}.title`) }}
        </div>
      </template>
      <template #item.actions="{ item }">
        <v-btn
          v-if="!isFinalJobStatus(item.status)"
          size="small"
          prepend-icon="mdi-cancel"
          @click.stop="cancel(item.id)"
        >
          {{ t('drawer.section.admin.ansible-service.jobs.cancel') }}
        </v-btn>
      </template>
    </v-data-table>
  </base-material-card>
</template>

<script setup lang="ts">
import {computed, onBeforeUnmount, onMounted, reactive, ref, watch} from "vue";
import {useRouter} from "vue-router";
import {useI18n} from "vue-i18n";
import type {AnsibleJobDTO} from "@/api/ansible-service/client";
import JobStatusChip from "@/components/jobs/JobStatusChip.vue";
import DeviceSelect from "@/components/resources/DeviceSelect.vue";
import {useAnsibleAdminStore} from "@/stores/ansibleAdminStore";
import type {SinceRange} from "@/stores/ansibleAdminStore";
import {JOB_STATUSES, formatDuration, formatJobDate, isFinalJobStatus, jobDurationMs} from "@/utils/jobStatus";
import {jobCause} from "@/utils/jobSteps";
import {stackedCells} from "@/utils/stackedCells";
import {useJobNames} from "@/utils/useJobNames";

const emit = defineEmits<{ (e: 'cancel-failed', id: string): void }>();

const {t} = useI18n();
const router = useRouter();
const store = useAnsibleAdminStore();
const {jobTitle, deviceNames} = useJobNames();

const filter = reactive({...store.filter, resourceId: store.filter.resourceId || null});
const sortBy = ref([{key: 'createdAt', order: 'desc' as const}]);
const now = ref(Date.now());
let ticker: ReturnType<typeof setInterval> | null = null;

const sinceItems = computed(() => (['1h', '24h', '7d', '30d', 'all'] as SinceRange[]).map(value => ({
    value,
    title: t(`drawer.section.admin.ansible-service.jobs.filter.${value === 'all' ? 'sinceAll' : 'since' + value}`),
})));

const headers = computed(() => {
    const col = (key: string) => t(`drawer.section.admin.ansible-service.jobs.column.${key}`);
    return [
        {title: t('admin.ansible.job'), key: 'title', value: (job: AnsibleJobDTO) => jobTitle(job)},
        {title: t('admin.ansible.device'), key: 'device', value: (job: AnsibleJobDTO) => deviceNames(job).join(', ') || '–'},
        {title: col('owner'), key: 'owner'},
        {title: col('image'), key: 'image'},
        {title: col('createdAt'), key: 'createdAt'},
        {title: col('duration'), key: 'duration', sortable: false},
        {title: col('status'), key: 'status'},
        {title: '', key: 'actions', sortable: false, align: 'end' as const},
    ];
});

const statusItems = computed(() => JOB_STATUSES.map(value => ({value, title: t(`jobs.status.${value}`)})));

let debounce: ReturnType<typeof setTimeout> | null = null;
watch(filter, () => {
    if (debounce) clearTimeout(debounce);
    debounce = setTimeout(() => {
        // a cleared v-text-field yields null
        store.loadAdminJobs({
            status: filter.status ?? null,
            resourceId: filter.resourceId ?? '',
            user: filter.user ?? '',
            since: filter.since,
        }).catch(() => undefined);
    }, 300);
});

function openJob(id?: string) {
    if (id) router.push({path: `/jobs/${id}`});
}

async function cancel(id?: string) {
    if (!id) return;
    try {
        await store.cancelJob(id);
    } catch {
        emit('cancel-failed', id);
    }
}

onMounted(() => {
    ticker = setInterval(() => { now.value = Date.now(); }, 1000);
});
onBeforeUnmount(() => {
    if (ticker) clearInterval(ticker);
    if (debounce) clearTimeout(debounce);
});
</script>

<style scoped>
.ansible-job-filter {
  display: grid;
  gap: 12px;
  grid-template-columns: repeat(auto-fit, minmax(min(200px, 100%), 1fr));
}

.ansible-jobs :deep(tbody tr) { cursor: pointer; }
.ansible-jobs__owner { max-width: 110px; font-size: 13px; }
.ansible-jobs__source { max-width: 260px; font-size: 13px; overflow-wrap: anywhere; }
</style>
