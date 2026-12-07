<template>
  <v-container fluid>
    <div
      v-if="loading"
      class="text-center"
    >
      <v-progress-circular
        :size="70"
        :width="7"
        color="primary"
        indeterminate
      />
    </div>
    <v-alert
      v-else-if="notFound"
      type="warning"
    >
      Job not found
    </v-alert>

    <base-material-card v-else-if="job">
      <template #heading>
        <overview-heading :text="`Job ${job.id}`" />
      </template>

      <v-row
        class="mb-2 align-center"
      >
        <v-col cols="auto">
          <v-btn
            variant="text"
            prepend-icon="mdi-arrow-left"
            to="/jobs"
          >
            Jobs
          </v-btn>
        </v-col>
        <v-col cols="auto">
          <job-status-chip :status="job.status" />
        </v-col>
        <v-col cols="auto">
          {{ formatDuration(jobDurationMs(job, now)) }}
        </v-col>
        <v-spacer />
        <v-col cols="auto">
          <v-btn
            v-if="!isFinal"
            color="error"
            prepend-icon="mdi-cancel"
            :loading="cancelling"
            @click="cancelDialog = true"
          >
            Cancel job
          </v-btn>
        </v-col>
      </v-row>

      <v-alert
        v-if="cancelError"
        type="error"
        class="mb-2"
        closable
        @click:close="cancelError = ''"
      >
        {{ cancelError }}
      </v-alert>

      <v-alert
        v-if="job.errorCode || job.errorMessage"
        type="error"
        class="mb-4"
      >
        <strong>{{ job.errorCode }}</strong><span v-if="job.errorCode && job.errorMessage">: </span>
        <span v-if="job.errorMessage">{{ job.errorMessage }}</span>
      </v-alert>

      <v-table
        density="compact"
        class="mb-4"
      >
        <tbody>
          <tr>
            <th>Service</th>
            <td>{{ job.serviceName }}</td>
          </tr>
          <tr>
            <th>Playbook</th>
            <td>{{ job.playbook }} <span v-if="job.ref">({{ job.ref }})</span></td>
          </tr>
          <tr>
            <th>Repository</th>
            <td>{{ job.repo }}</td>
          </tr>
          <tr>
            <th>Image</th>
            <td>{{ job.image }}</td>
          </tr>
          <tr v-if="job.resourceIds && job.resourceIds.length">
            <th>{{ job.resourceIds.length > 1 ? 'Resources' : 'Resource' }}</th>
            <td>
              <div
                v-for="resourceId in job.resourceIds"
                :key="resourceId"
              >
                {{ resourceId }}
              </div>
            </td>
          </tr>
          <tr>
            <th>Owner</th>
            <td>{{ job.owner }}</td>
          </tr>
          <tr>
            <th>Created</th>
            <td>{{ formatJobDate(job.createdAt) }}</td>
          </tr>
          <tr>
            <th>Started</th>
            <td>{{ formatJobDate(job.startedAt) }}</td>
          </tr>
          <tr>
            <th>Finished</th>
            <td>{{ formatJobDate(job.finishedAt) }}</td>
          </tr>
        </tbody>
      </v-table>

      <v-tabs
        v-model="tab"
        class="mb-2"
      >
        <v-tab value="logs">
          Log
        </v-tab>
        <v-tab value="events">
          Events ({{ events.length }})
        </v-tab>
        <v-tab value="recap">
          Play recap
        </v-tab>
      </v-tabs>

      <v-window v-model="tab">
        <v-window-item value="logs">
          <v-alert
            v-if="logPurgedNotice"
            type="info"
            variant="tonal"
            icon="mdi-broom"
          >
            {{ logPurgedNotice }}
          </v-alert>
          <div
            v-else
            class="d-flex align-center mb-1"
          >
            <v-chip
              v-if="streaming"
              size="x-small"
              color="primary"
              prepend-icon="mdi-access-point"
            >
              live
            </v-chip>
            <v-spacer />
            <v-checkbox
              v-model="followLog"
              label="Follow"
              density="compact"
              hide-details
            />
          </div>
          <pre
            v-if="!logPurgedNotice"
            ref="logElement"
            class="job-log"
          >{{ logText }}</pre>
        </v-window-item>

        <v-window-item value="events">
          <v-data-table
            :headers="eventHeaders"
            :items="events"
            item-key="counter"
            density="compact"
            :items-per-page="25"
          >
            <template #item.failed="{ item }">
              <v-icon
                v-if="item.failed"
                color="error"
              >
                mdi-alert-circle-outline
              </v-icon>
            </template>
            <template #item.created="{ item }">
              {{ formatJobDate(item.created) }}
            </template>
          </v-data-table>
        </v-window-item>

        <v-window-item value="recap">
          <v-data-table
            v-if="recapItems.length > 0"
            :headers="recapHeaders"
            :items="recapItems"
            item-key="host"
            density="compact"
            hide-default-footer
          />
          <no-item-available-note
            v-else
            item="play recap"
          />
        </v-window-item>
      </v-window>
    </base-material-card>

    <v-dialog
      v-model="cancelDialog"
      max-width="420"
    >
      <v-card>
        <v-card-title>Cancel job?</v-card-title>
        <v-card-text>The running playbook will be stopped.</v-card-text>
        <v-card-actions>
          <v-spacer />
          <v-btn @click="cancelDialog = false">
            No
          </v-btn>
          <v-btn
            color="error"
            @click="cancelJob"
          >
            Cancel job
          </v-btn>
        </v-card-actions>
      </v-card>
    </v-dialog>
  </v-container>
</template>

<script setup lang="ts">
import {computed, nextTick, onBeforeUnmount, onMounted, ref, watch} from "vue";
import {isAxiosError} from "axios";
import OverviewHeading from "@/components/base/OverviewHeading.vue";
import NoItemAvailableNote from "@/components/base/NoItemAvailableNote.vue";
import JobStatusChip from "@/components/jobs/JobStatusChip.vue";
import AnsibleServiceClient from "@/api/ansible-service/ansible-service-client";
import {streamJobLogs} from "@/api/ansible-service/ansible-service-sse";
import type {AnsibleJobDTO, AnsibleJobEventDTO} from "@/api/ansible-service/client";
import {formatDuration, formatJobDate, isFinalJobStatus, jobDurationMs, jobLogPurgedNotice} from "@/utils/jobStatus";
import {useJobsStore} from "@/stores/jobsStore";

const props = defineProps<{ jobId: string }>();

const jobsStore = useJobsStore();
const job = ref<AnsibleJobDTO | null>(null);
const events = ref<AnsibleJobEventDTO[]>([]);
const logLines = ref<string[]>([]);
const loading = ref(true);
const notFound = ref(false);
const streaming = ref(false);
const tab = ref('logs');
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
const logPurgedNotice = computed(() => jobLogPurgedNotice(job.value));

const eventHeaders = [
  {title: '#', key: 'counter'},
  {title: 'Event', key: 'event'},
  {title: 'Host', key: 'host'},
  {title: 'Task', key: 'task'},
  {title: 'Failed', key: 'failed'},
  {title: 'Time', key: 'created'},
];
const recapHeaders = [
  {title: 'Host', key: 'host'},
  {title: 'ok', key: 'ok'},
  {title: 'changed', key: 'changed'},
  {title: 'failures', key: 'failures'},
  {title: 'unreachable', key: 'unreachable'},
  {title: 'skipped', key: 'skipped'},
  {title: 'rescued', key: 'rescued'},
  {title: 'ignored', key: 'ignored'},
];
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
      ? (e.response.data?.detail ?? 'Job cannot be canceled any more')
      : 'Cancel failed';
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
.job-log {
  background: #1e1e1e;
  color: #d4d4d4;
  font-family: monospace;
  font-size: 0.85rem;
  padding: 12px;
  height: 480px;
  overflow: auto;
  white-space: pre-wrap;
  word-break: break-all;
}
</style>
