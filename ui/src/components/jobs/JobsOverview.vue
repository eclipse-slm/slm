<template>
  <base-page-header
    :title="$t('jobs.title')"
    :text="$t('jobs.intro')"
  />

  <v-progress-linear
    v-if="loading"
    indeterminate
    color="secondary"
  />

  <base-empty-state
    v-else-if="failed"
    icon="mdi-alert-circle-outline"
    :title="$t('jobs.loadFailed')"
  >
    <v-btn @click="jobsStore.updateStore()">
      {{ $t('jobs.retry') }}
    </v-btn>
  </base-empty-state>

  <base-empty-state
    v-else-if="jobsStore.jobs.length === 0"
    icon="mdi-format-list-checks"
    :title="$t('jobs.empty')"
    :text="$t('jobs.emptyText')"
  />

  <template v-else>
    <div class="job-filter">
      <v-text-field
        v-model="search"
        :label="$t('jobs.search')"
        prepend-inner-icon="mdi-magnify"
        density="compact"
        clearable
        hide-details
      />
      <v-chip-group
        v-model="statusFilter"
        multiple
        column
        selected-class="text-secondary"
      >
        <v-chip
          v-for="{status, count} in statusCounts"
          :key="status"
          :value="status"
          filter
        >
          {{ $t(`jobs.status.${status}`) }} · {{ count }}
        </v-chip>
      </v-chip-group>
    </div>

    <base-empty-state
      v-if="filteredJobs.length === 0"
      icon="mdi-magnify-close"
      :title="$t('jobs.noMatch')"
      :text="$t('jobs.noMatchText')"
    >
      <v-btn @click="showAll">
        {{ $t('jobs.showAll') }}
      </v-btn>
    </base-empty-state>

    <base-material-card v-else>
      <v-data-table
        id="jobsTable"
        v-model:sort-by="sortBy"
        class="slm-stack job-table"
        :headers="headers"
        :items="filteredJobs"
        :items-per-page="50"
        :cell-props="stackedCells"
        item-value="id"
        hover
        @click:row="(_event: unknown, row: {item: JobRow}) => router.push(`/jobs/${row.item.id}`)"
      >
        <template #item.title="{ item }">
          <router-link
            :to="`/jobs/${item.id}`"
            class="job-table__link"
            @click.stop
          >
            {{ item.title }}
          </router-link>
          <div
            v-if="item.cause"
            class="text-muted job-table__cause"
          >
            {{ item.cause }}
          </div>
        </template>
        <template #item.createdAt="{ item }">
          {{ formatJobDate(item.createdAt, false) }}
        </template>
        <template #item.duration="{ item }">
          {{ formatDuration(jobDurationMs(item.job, now)) }}
        </template>
        <template #item.status="{ item }">
          <job-status-chip :status="item.status" />
        </template>
      </v-data-table>
    </base-material-card>
  </template>
</template>

<script setup lang="ts">
import {computed, onBeforeUnmount, onMounted, ref} from 'vue';
import {useI18n} from 'vue-i18n';
import {useRoute, useRouter} from 'vue-router';
import ApiState from '@/api/apiState';
import type {AnsibleJobDTO} from '@/api/ansible-service/client';
import JobStatusChip from '@/components/jobs/JobStatusChip.vue';
import {useJobsStore} from '@/stores/jobsStore';
import {jobCause} from '@/utils/jobSteps';
import {JOB_STATUSES, formatDuration, formatJobDate, jobDurationMs} from '@/utils/jobStatus';
import {stackedCells} from '@/utils/stackedCells';
import {useJobNames} from '@/utils/useJobNames';

interface JobRow {
  id: string;
  title: string;
  cause?: string;
  device: string;
  createdAt?: string;
  status?: string;
  job: AnsibleJobDTO;
}

const {t} = useI18n();
const route = useRoute();
const router = useRouter();
const jobsStore = useJobsStore();
const {jobTitle, deviceNames} = useJobNames();

// Other pages link here with ?status=FAILED or ?search=<text>
const search = ref<string | null>(String(route.query.search ?? ''));
const statusFilter = ref<string[]>([route.query.status ?? []].flat().map(String));
const sortBy = ref([{key: 'createdAt', order: 'desc' as const}]);
const now = ref(Date.now());

const loading = computed(() => jobsStore.apiState === ApiState.INIT || jobsStore.apiState === ApiState.LOADING);
const failed = computed(() => jobsStore.apiState === ApiState.ERROR);

const rows = computed<JobRow[]>(() => jobsStore.jobs.map(job => {
  const names = deviceNames(job);
  const cause = jobCause(job);
  return {
    id: job.id!,
    title: jobTitle(job),
    cause: cause && t(`jobs.cause.${cause}.title`),
    device: names.length > 1 ? t('jobs.moreDevices', {name: names[0], count: names.length - 1}) : names[0] ?? '–',
    createdAt: job.createdAt,
    status: job.status,
    job,
  };
}));

const statusCounts = computed(() => JOB_STATUSES
  .map(status => ({status, count: jobsStore.jobs.filter(job => job.status === status).length}))
  .filter(({status, count}) => count > 0 || statusFilter.value.includes(status)));

const filteredJobs = computed(() => {
  const text = (search.value ?? '').trim().toLowerCase();
  return rows.value.filter(row => (statusFilter.value.length === 0 || statusFilter.value.includes(row.status ?? ''))
    && [row.title, row.cause, row.id, ...(text ? deviceNames(row.job) : [])].join('\n').toLowerCase().includes(text));
});

const headers = computed(() => [
  {title: t('jobs.column.job'), key: 'title'},
  {title: t('jobs.column.device'), key: 'device'},
  {title: t('jobs.column.started'), key: 'createdAt'},
  {title: t('jobs.column.duration'), key: 'duration', sortable: false},
  {title: t('jobs.column.status'), key: 'status'},
]);

function showAll() {
  search.value = '';
  statusFilter.value = [];
}

let ticker: ReturnType<typeof setInterval>;
onMounted(() => {
  ticker = setInterval(() => { now.value = Date.now(); }, 1000);
});
onBeforeUnmount(() => clearInterval(ticker));
</script>

<style scoped>
.job-filter {
  display: grid;
  gap: 8px 16px;
  align-items: center;
  grid-template-columns: minmax(0, 380px) minmax(0, 1fr);
}

.job-table :deep(tbody tr) { cursor: pointer; }

.job-table__link {
  font-weight: 600;
  color: rgb(var(--v-theme-heading));
  text-decoration: none;
}

.job-table__cause { font-size: 13px; }

@media (max-width: 760px) {
  .job-filter { grid-template-columns: minmax(0, 1fr); }
}
</style>
