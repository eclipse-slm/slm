<template>
  <v-progress-linear
    v-if="loading"
    indeterminate
    color="secondary"
  />

  <template v-else-if="!job">
    <base-page-header
      :title="$t('jobs.title')"
      :back="{title: $t('jobs.back'), to: '/jobs'}"
    />
    <base-empty-state
      icon="mdi-magnify-close"
      :title="$t(notFound ? 'jobs.detail.notFound' : 'jobs.loadFailed')"
      :text="notFound ? $t('jobs.detail.notFoundText') : undefined"
    />
  </template>

  <template v-else>
    <base-page-header
      :title="jobTitle(job)"
      :back="{title: $t('jobs.back'), to: '/jobs'}"
    >
      <template #status>
        <job-status-chip :status="job.status" />
      </template>
      <template #text>
        {{ [deviceNames(job).join(', '), formatDuration(jobDurationMs(job, now))].filter(Boolean).join(' · ') }}
      </template>
      <v-btn
        v-if="!isFinal"
        prepend-icon="mdi-cancel"
        :loading="cancelling"
        @click="cancelDialog = true"
      >
        {{ $t('jobs.cancel.action') }}
      </v-btn>
    </base-page-header>

    <v-alert
      v-if="cancelError"
      type="error"
      closable
      @click:close="cancelError = ''"
    >
      {{ cancelError }}
    </v-alert>

    <v-alert
      v-if="cause"
      type="error"
    >
      <strong>{{ $t(`jobs.cause.${cause}.title`) }}.</strong> {{ $t(`jobs.cause.${cause}.next`) }}
      <div
        v-if="job.errorMessage"
        class="job-message mono"
      >
        {{ job.errorMessage }}
      </div>
    </v-alert>

    <div class="slm-two">
      <div class="job-main">
        <v-tabs
          v-model="tab"
          show-arrows
        >
          <v-tab
            v-for="key in ['progress', 'log', 'events', 'recap']"
            :key="key"
            :value="key"
          >
            {{ $t(`jobs.tab.${key}`) }}
          </v-tab>
        </v-tabs>

        <job-steps
          v-if="tab === 'progress'"
          :steps="steps"
        />

        <template v-else-if="tab === 'log'">
          <v-alert
            v-if="logPurgedNotice"
            type="info"
            icon="mdi-broom"
          >
            {{ logPurgedNotice }}
          </v-alert>
          <template v-else>
            <div class="d-flex align-center">
              <base-status-chip
                v-if="streaming"
                tone="info"
                live
                :text="$t('jobs.log.live')"
              />
              <v-spacer />
              <v-checkbox
                v-model="followLog"
                :label="$t('jobs.log.follow')"
                density="compact"
                hide-details
              />
            </div>
            <pre
              ref="logElement"
              class="job-log"
            >{{ logText || $t('jobs.log.empty') }}</pre>
          </template>
        </template>

        <base-material-card v-else-if="tab === 'events'">
          <v-data-table
            class="slm-stack"
            :headers="eventHeaders"
            :items="events"
            item-value="counter"
            density="compact"
            :items-per-page="25"
            :cell-props="stackedCells"
            :no-data-text="$t('jobs.event.empty')"
          >
            <template #item.failed="{ item }">
              <base-status-chip
                v-if="item.failed"
                tone="error"
                :text="$t('jobs.step.failed')"
              />
            </template>
            <template #item.created="{ item }">
              {{ formatJobDate(item.created) }}
            </template>
          </v-data-table>
        </base-material-card>

        <base-material-card v-else-if="recapItems.length > 0">
          <v-data-table
            class="slm-stack"
            :headers="recapHeaders"
            :items="recapItems"
            item-value="host"
            density="compact"
            :items-per-page="-1"
            :cell-props="stackedCells"
            hide-default-footer
          />
        </base-material-card>
        <base-empty-state
          v-else
          icon="mdi-clipboard-text-clock-outline"
          :title="$t('jobs.recap.empty')"
          :text="$t('jobs.recap.emptyText')"
        />
      </div>

      <base-material-card>
        <dl class="job-facts">
          <template v-if="job.resourceIds?.length">
            <dt>{{ $t('jobs.detail.devices', job.resourceIds.length) }}</dt>
            <dd>
              <router-link
                v-for="(name, index) in deviceNames(job)"
                :key="job.resourceIds[index]"
                :to="`/resources/instances/${job.resourceIds[index]}`"
                class="d-block"
              >
                {{ name }}
              </router-link>
            </dd>
          </template>
          <template
            v-for="fact in facts"
            :key="fact.key"
          >
            <dt>{{ $t(`jobs.detail.${fact.key}`) }}</dt>
            <dd :class="{mono: fact.mono}">
              {{ fact.value }}
            </dd>
          </template>
        </dl>
      </base-material-card>
    </div>

    <ConfirmDialog
      :show="cancelDialog"
      attention
      :title="$t('jobs.cancel.title')"
      :text="$t('jobs.cancel.text')"
      :confirm-button-label="$t('jobs.cancel.action')"
      :cancel-button-label="$t('jobs.cancel.keep')"
      @canceled="cancelDialog = false"
      @confirmed="cancelJob"
    />
  </template>
</template>

<script setup lang="ts">
import {computed, nextTick, onBeforeUnmount, onMounted, ref, watch} from "vue";
import {isAxiosError} from "axios";
import {useI18n} from "vue-i18n";
import ConfirmDialog from "@/components/base/ConfirmDialog.vue";
import JobSteps from "@/components/jobs/JobSteps.vue";
import JobStatusChip from "@/components/jobs/JobStatusChip.vue";
import AnsibleServiceClient from "@/api/ansible-service/ansible-service-client";
import {streamJobLogs} from "@/api/ansible-service/ansible-service-sse";
import type {AnsibleJobDTO, AnsibleJobEventDTO} from "@/api/ansible-service/client";
import {formatDuration, formatJobDate, isFinalJobStatus, jobDurationMs} from "@/utils/jobStatus";
import {jobCause, jobSteps, type JobStep} from "@/utils/jobSteps";
import {stackedCells} from "@/utils/stackedCells";
import {useJobNames} from "@/utils/useJobNames";
import {useJobsStore} from "@/stores/jobsStore";

const props = defineProps<{ jobId: string }>();

const {t} = useI18n();
const jobsStore = useJobsStore();
const {jobTitle, deviceNames} = useJobNames();
const job = ref<AnsibleJobDTO | null>(null);
const events = ref<AnsibleJobEventDTO[]>([]);
const logLines = ref<string[]>([]);
const loading = ref(true);
const notFound = ref(false);
const streaming = ref(false);
const tab = ref('progress');
const followLog = ref(true);
const cancelDialog = ref(false);
const cancelling = ref(false);
const cancelError = ref('');
const now = ref(Date.now());
const logElement = ref<HTMLElement | null>(null);

let closeStream: (() => void) | null = null;
let ticker: ReturnType<typeof setInterval> | null = null;
let poller: ReturnType<typeof setInterval> | null = null;

const isFinal = computed(() => isFinalJobStatus(job.value?.status));
const logText = computed(() => logLines.value.join('\n'));
// the log retention of the ansible_service removed the log (the job and its events are kept)
const logPurgedNotice = computed(() => {
  const {logsPurgedAt, logRetentionDays: days} = job.value ?? {};
  if (!logsPurgedAt) return null;
  return [
    t('jobs.log.purged', {date: formatJobDate(logsPurgedAt)}),
    days ? t('jobs.log.retention', {count: days}, days) : '',
    t('jobs.log.purgedKept'),
  ].filter(Boolean).join(' ');
});

// The time before the first task (queue, repository, image) is a step of its own
const steps = computed<JobStep[]>(() => {
  if (!job.value) return [];
  const tasks = jobSteps(events.value, job.value);
  const state = tasks.length > 0 || job.value.status === 'SUCCESSFUL' ? 'done'
    : !isFinal.value ? 'running' : job.value.status === 'CANCELED' ? 'stopped' : 'failed';
  return [{name: t('jobs.step.prepare'), state}, ...tasks];
});
const cause = computed(() => job.value ? jobCause(job.value, steps.value) : undefined);

const facts = computed(() => {
  const j = job.value;
  return [
    {key: 'service', value: j?.serviceName, mono: true},
    {key: 'playbook', value: [j?.playbook, j?.ref && `(${j.ref})`].filter(Boolean).join(' '), mono: true},
    {key: 'repository', value: j?.repo, mono: true},
    {key: 'image', value: j?.image, mono: true},
    {key: 'owner', value: j?.owner, mono: true},
    {key: 'created', value: formatJobDate(j?.createdAt)},
    {key: 'started', value: formatJobDate(j?.startedAt)},
    {key: 'finished', value: formatJobDate(j?.finishedAt)},
    {key: 'id', value: j?.id, mono: true},
  ].filter(fact => fact.value);
});

const eventHeaders = computed(() => [
  {title: t('jobs.event.number'), key: 'counter'},
  {title: t('jobs.event.event'), key: 'event'},
  {title: t('jobs.event.host'), key: 'host'},
  {title: t('jobs.event.task'), key: 'task'},
  {title: t('jobs.event.failed'), key: 'failed'},
  {title: t('jobs.event.time'), key: 'created'},
]);
const recapHeaders = computed(() => ['host', 'ok', 'changed', 'failures', 'unreachable', 'skipped', 'rescued', 'ignored']
  .filter(key => !['rescued', 'ignored'].includes(key) || recapItems.value.some(item => item[key as 'rescued' | 'ignored']))
  .map(key => ({title: t(`jobs.recap.${key}`), key})));
const recapItems = computed(() =>
  Object.entries(job.value?.recap ?? {}).map(([host, recap]) => ({host, ...recap})));

async function loadJob() {
  try {
    job.value = (await AnsibleServiceClient.jobsApi.getJob(props.jobId)).data;
  } catch (e: unknown) {
    if (isAxiosError(e) && e.response?.status === 404) notFound.value = true;
    else console.error(e);
  }
}

async function loadEvents() {
  try {
    events.value = (await AnsibleServiceClient.jobsApi.getJobEvents(props.jobId)).data;
  } catch (e) {
    console.error(e);
  }
}

async function loadFullLog() {
  if (logPurgedNotice.value) {
    logLines.value = [];
    return;
  }
  try {
    const text = (await AnsibleServiceClient.jobsApi.getJobLogs(props.jobId)).data as unknown as string;
    logLines.value = text ? text.replace(/\n$/, '').split('\n') : [];
  } catch (e) {
    console.error(e);
  }
}

function stopStream() {
  closeStream?.();
  closeStream = null;
  streaming.value = false;
}

function startStream() {
  stopStream();
  streaming.value = true;
  closeStream = streamJobLogs(props.jobId, {
    onLog: (line) => { logLines.value.push(line); },
    // a re-opened stream may replay already known lines: start from an empty buffer
    onReconnect: () => { logLines.value = []; },
    onStatus: async () => {
      stopStream();
      await Promise.all([loadJob(), loadEvents(), loadFullLog()]);
      jobsStore.getJobs().catch(() => undefined);
    },
    onError: (e) => console.warn('Job log stream error', e),
  });
}

async function cancelJob() {
  cancelDialog.value = false;
  cancelling.value = true;
  cancelError.value = '';
  try {
    await AnsibleServiceClient.jobsApi.cancelJob(props.jobId);
    await loadJob();
  } catch (e: unknown) {
    cancelError.value = isAxiosError<{ detail?: string }>(e) && e.response?.status === 409
      ? (e.response.data?.detail ?? t('jobs.cancel.tooLate'))
      : t('jobs.cancel.failed');
    await loadJob();
  } finally {
    cancelling.value = false;
  }
}

watch(logLines, () => {
  if (followLog.value) {
    nextTick(() => {
      if (logElement.value) logElement.value.scrollTop = logElement.value.scrollHeight;
    });
  }
}, {deep: true});

onMounted(async () => {
  await loadJob();
  loading.value = false;
  if (!job.value) return;
  await Promise.all([loadEvents(), loadFullLog()]);
  if (!isFinal.value) {
    startStream();
  }
  ticker = setInterval(() => { now.value = Date.now(); }, 1000);
  // job status (PENDING -> RUNNING), events and recap are refreshed while the job is active
  poller = setInterval(async () => {
    if (isFinal.value) return;
    await Promise.all([loadJob(), loadEvents()]);
    if (isFinal.value) {
      stopStream();
      await loadFullLog();
    }
  }, 3000);
});

onBeforeUnmount(() => {
  stopStream();
  if (ticker) clearInterval(ticker);
  if (poller) clearInterval(poller);
});
</script>

<style scoped>
.job-main {
  display: grid;
  gap: 16px;
  grid-template-columns: minmax(0, 1fr);
}

.job-message {
  margin-top: 6px;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
}

.job-log {
  height: 480px;
  margin: 0;
  padding: 14px 16px;
  overflow: auto;
  border-radius: 12px;
  background: rgb(var(--v-theme-navigation));
  color: rgb(var(--v-theme-on-navigation));
  font-size: 13px;
  white-space: pre-wrap;
  word-break: break-all;
}

.job-facts {
  display: grid;
  gap: 10px 16px;
  margin: 0;
  grid-template-columns: max-content minmax(0, 1fr);
}

.job-facts dt { color: rgb(var(--v-theme-muted)); }
.job-facts dd { margin: 0; overflow-wrap: anywhere; }
</style>
