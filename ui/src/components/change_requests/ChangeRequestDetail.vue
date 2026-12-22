<template>
  <v-container
    fluid
    class="cr-detail"
    :class="{ 'cr-detail--mobile': smAndDown }"
  >
    <div class="mb-2">
      <v-btn
        variant="text"
        prepend-icon="mdi-arrow-left"
        to="/change-requests"
        class="px-1"
      >
        Change requests
      </v-btn>
    </div>

    <div
      v-if="loading && !cr"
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
      v-if="error"
      type="error"
      variant="tonal"
    >
      {{ error }}
    </v-alert>

    <template v-if="cr">
      <!-- Header -->
      <v-card class="mb-4">
        <v-card-text>
          <div class="d-flex flex-wrap align-center ga-2 mb-2">
            <change-request-state-chip :state="cr.state" />
            <risk-class-chip
              :level="cr.riskClass"
              :risk-classes="store.riskClasses"
            />
            <v-chip
              size="small"
              variant="outlined"
              :prepend-icon="changeRequestActionIcon(cr.action)"
            >
              {{ cr.action }}
            </v-chip>
            <v-chip
              v-if="cr.type && cr.type !== 'STANDARD'"
              size="small"
              variant="flat"
              :color="cr.type === 'EMERGENCY' ? 'error' : 'grey'"
            >
              {{ cr.type }}
            </v-chip>
            <v-chip
              v-if="cr.archived"
              size="small"
              variant="outlined"
              prepend-icon="mdi-archive-outline"
            >
              Archived
            </v-chip>
          </div>
          <h2 class="text-headline-small cr-title mb-3">
            {{ cr.title || shortId(cr.id) }}
          </h2>

          <dl class="cr-facts">
            <dt>Requester</dt>
            <dd>
              <requester-label :requester="cr.requester" />
              <span
                v-if="cr.requester?.type === 'AGENT'"
                class="text-medium-emphasis"
              > (agent)</span>
            </dd>

            <template v-if="viaText">
              <dt>Via</dt>
              <dd>{{ viaText }}</dd>
            </template>

            <template v-if="cr.trigger?.type || cr.trigger?.ref">
              <dt>Trigger</dt>
              <dd>
                {{ cr.trigger?.type }}
                <a
                  v-if="isLink(cr.trigger?.ref)"
                  :href="cr.trigger?.ref"
                  target="_blank"
                  rel="noreferrer noopener"
                >{{ cr.trigger?.ref }}</a>
                <span v-else-if="cr.trigger?.ref"> · {{ cr.trigger?.ref }}</span>
              </dd>
            </template>

            <template v-if="cr.model?.name">
              <dt>Model</dt>
              <dd>
                {{ [cr.model?.name, cr.model?.version].filter(Boolean).join(' ') }}
                <span
                  v-if="cr.model?.hash"
                  class="text-medium-emphasis cr-mono"
                > ({{ cr.model?.hash }})</span>
              </dd>
            </template>

            <dt>Target</dt>
            <dd>
              <span v-if="cr.targetServiceInstanceId">
                Service <span class="cr-mono">{{ cr.targetServiceInstanceId }}</span>
              </span>
              <span v-if="cr.targetServiceInstanceId && cr.targetResourceId"> on </span>
              <span v-if="cr.targetResourceId">
                {{ resourceName ? resourceName : 'Resource' }}
                <span
                  v-if="!resourceName"
                  class="cr-mono"
                >{{ cr.targetResourceId }}</span>
              </span>
            </dd>

            <template v-if="cr.fromVersionId || cr.toVersionId">
              <dt>Version</dt>
              <dd class="cr-mono">
                {{ shortId(cr.fromVersionId) || '–' }} → {{ shortId(cr.toVersionId) || '–' }}
              </dd>
            </template>

            <dt>Created</dt>
            <dd>{{ formatChangeRequestDate(cr.createdAt) }}</dd>
            <template v-if="cr.submittedAt">
              <dt>Submitted</dt>
              <dd>{{ formatChangeRequestDate(cr.submittedAt) }}</dd>
            </template>
            <template v-if="cr.decidedAt">
              <dt>Decided</dt>
              <dd>{{ formatChangeRequestDate(cr.decidedAt) }}</dd>
            </template>
            <template v-if="cr.finishedAt">
              <dt>Finished</dt>
              <dd>{{ formatChangeRequestDate(cr.finishedAt) }}</dd>
            </template>
          </dl>
        </v-card-text>
      </v-card>

      <!-- Escalation: the agent (or requester) wants more than the risk class allows without a person -->
      <v-alert
        v-if="(cr.escalationReasons ?? []).length > 0"
        type="warning"
        variant="elevated"
        prominent
        icon="mdi-alert-octagon"
        class="mb-4"
        title="Escalated: needs a human decision"
      >
        <ul class="cr-reasons">
          <li
            v-for="(reason, index) in cr.escalationReasons"
            :key="index"
          >
            {{ reason }}
          </li>
        </ul>
      </v-alert>

      <v-alert
        v-if="cr.reviewStatus === 'PENDING'"
        type="info"
        variant="tonal"
        class="mb-4"
        icon="mdi-eye-check-outline"
        title="Review pending"
      >
        Auto-approved change; a person has to confirm it<span v-if="cr.reviewDueAt">
          by {{ formatChangeRequestDate(cr.reviewDueAt) }}</span>.
      </v-alert>

      <v-alert
        v-if="cr.executionDetail"
        :type="cr.state === 'FAILED' ? 'error' : 'info'"
        variant="tonal"
        class="mb-4"
        title="Execution"
      >
        <div class="cr-prewrap">
          {{ cr.executionDetail }}
        </div>
      </v-alert>

      <v-row>
        <v-col
          cols="12"
          lg="7"
        >
          <!-- Justification -->
          <v-card
            class="mb-4"
            title="Justification"
          >
            <v-card-text class="cr-prewrap">
              {{ cr.description || 'No justification given.' }}
            </v-card-text>
          </v-card>

          <!-- Structured changes -->
          <v-card
            v-if="(cr.changes ?? []).length > 0"
            class="mb-4"
            title="Changes"
          >
            <v-card-text
              v-if="declaredByRequester"
              class="pb-0 text-medium-emphasis"
            >
              Rows marked "reported" were stated by the requester (for changes of a device: by the device). The SLM has
              not verified their old and new values.
            </v-card-text>
            <v-table
              density="compact"
              class="cr-changes"
            >
              <thead>
                <tr>
                  <th>Key</th>
                  <th>Old</th>
                  <th>New</th>
                </tr>
              </thead>
              <tbody>
                <tr
                  v-for="(change, index) in cr.changes"
                  :key="index"
                >
                  <td class="cr-mono">
                    {{ change.key }}
                    <v-chip
                      v-if="(change as { recordedBy?: string }).recordedBy === 'REQUESTER'"
                      size="x-small"
                      class="ml-1"
                    >
                      reported
                    </v-chip>
                  </td>
                  <td class="cr-mono cr-old">
                    {{ change.oldValue ?? '–' }}
                  </td>
                  <td class="cr-mono cr-new">
                    {{ change.newValue ?? '–' }}
                  </td>
                </tr>
              </tbody>
            </v-table>
          </v-card>

          <!-- Diff -->
          <v-card
            v-if="cr.diffText || cr.diffRef"
            class="mb-4"
            title="Diff"
          >
            <v-card-text>
              <div
                v-if="cr.diffRef"
                class="mb-2 cr-break"
              >
                <a
                  v-if="isLink(cr.diffRef)"
                  :href="cr.diffRef"
                  target="_blank"
                  rel="noreferrer noopener"
                >
                  <v-icon
                    icon="mdi-open-in-new"
                    size="small"
                  /> {{ cr.diffRef }}
                </a>
                <span
                  v-else
                  class="cr-mono"
                >{{ cr.diffRef }}</span>
              </div>
              <pre
                v-if="cr.diffText"
                class="cr-diff"
              ><span
                v-for="(line, index) in diffLines(cr.diffText)"
                :key="index"
                :class="`cr-diff-${line.kind}`"
              >{{ line.text }}
</span></pre>
            </v-card-text>
          </v-card>

          <!-- Evidence -->
          <v-card
            v-if="(cr.evidence ?? []).length > 0"
            class="mb-4"
            title="Evidence"
          >
            <v-list density="compact">
              <v-list-item
                v-for="(evidence, index) in cr.evidence"
                :key="index"
                :title="evidence.type"
                :subtitle="evidence.summary"
                lines="two"
              >
                <template #prepend>
                  <v-icon
                    :icon="evidenceStatusIcon(evidence.status)"
                    :color="evidenceStatusColor(evidence.status)"
                    style="opacity: 1"
                    :title="evidence.status"
                  />
                </template>
                <template
                  v-if="evidence.ref"
                  #append
                >
                  <v-btn
                    v-if="isLink(evidence.ref)"
                    :href="evidence.ref"
                    target="_blank"
                    rel="noreferrer noopener"
                    icon="mdi-open-in-new"
                    variant="text"
                    size="small"
                    :title="evidence.ref"
                    :aria-label="`Open evidence ${evidence.type}`"
                  />
                  <span
                    v-else
                    class="cr-mono text-medium-emphasis cr-break"
                  >{{ evidence.ref }}</span>
                </template>
              </v-list-item>
            </v-list>
          </v-card>
        </v-col>

        <v-col
          cols="12"
          lg="5"
        >
          <!-- Approvals -->
          <v-card class="mb-4">
            <v-card-item>
              <v-card-title>Approvals</v-card-title>
              <v-card-subtitle>{{ approvalProgressText(cr) }}</v-card-subtitle>
            </v-card-item>
            <v-progress-linear
              v-if="(cr.requiredApprovals ?? 0) > 0"
              :model-value="Math.min(100, 100 * humanApprovalCount(cr) / (cr.requiredApprovals ?? 1))"
              color="success"
              height="6"
            />
            <v-list
              v-if="(cr.approvals ?? []).length > 0"
              density="compact"
            >
              <v-list-item
                v-for="(approval, index) in cr.approvals"
                :key="index"
                :subtitle="`${formatChangeRequestDate(approval.decidedAt)}${approval.comment ? ' · ' + approval.comment : ''}`"
                lines="two"
              >
                <template #prepend>
                  <v-icon
                    :icon="approval.decision === 'APPROVED' ? 'mdi-check-circle' : 'mdi-close-circle'"
                    :color="approval.decision === 'APPROVED' ? 'success' : 'error'"
                    style="opacity: 1"
                  />
                </template>
                <template #title>
                  <v-icon
                    v-if="approval.approverType === 'POLICY'"
                    icon="mdi-file-document-check-outline"
                    size="small"
                    title="Policy"
                  />
                  {{ approval.approverName || approval.approverRef }}
                </template>
              </v-list-item>
            </v-list>
            <v-card-text
              v-else
              class="text-medium-emphasis"
            >
              No decisions yet.
            </v-card-text>
          </v-card>

          <!-- Jobs -->
          <v-card
            v-if="(cr.jobIds ?? []).length > 0"
            class="mb-4"
            title="Jobs"
          >
            <v-list density="compact">
              <v-list-item
                v-for="jobId in cr.jobIds"
                :key="jobId"
                :to="`/jobs/${jobId}`"
                prepend-icon="mdi-account-hard-hat"
                append-icon="mdi-chevron-right"
              >
                <v-list-item-title class="cr-mono">
                  {{ jobId }}
                </v-list-item-title>
              </v-list-item>
            </v-list>
          </v-card>

          <!-- Log -->
          <v-card
            v-if="(cr.log ?? []).length > 0"
            class="mb-4"
            title="History"
          >
            <v-card-text>
              <v-timeline
                side="end"
                density="compact"
                truncate-line="both"
              >
                <v-timeline-item
                  v-for="(entry, index) in cr.log"
                  :key="index"
                  size="x-small"
                  :dot-color="logColor(entry.type)"
                >
                  <div class="text-body-medium font-weight-medium">
                    {{ entry.type }}
                    <span class="text-medium-emphasis font-weight-regular">· {{ entry.actor }}</span>
                  </div>
                  <div class="text-body-small text-medium-emphasis">
                    {{ formatChangeRequestDate(entry.occurredAt) }}
                  </div>
                  <div
                    v-if="entry.message"
                    class="text-body-small cr-prewrap"
                  >
                    {{ entry.message }}
                  </div>
                </v-timeline-item>
              </v-timeline>
            </v-card-text>
          </v-card>
        </v-col>
      </v-row>

      <!-- Actions: inline on wide screens, a bar fixed to the bottom on phones/tablets -->
      <div
        v-if="hasActions"
        class="cr-actions"
        :class="{ 'cr-actions--mobile': smAndDown }"
      >
        <div class="cr-actions-secondary">
          <v-btn
            v-if="actions.submit"
            variant="tonal"
            prepend-icon="mdi-send"
            :loading="running === 'submit'"
            @click="command('submit')"
          >
            Submit
          </v-btn>
          <v-btn
            v-if="actions.execute"
            color="primary"
            variant="flat"
            prepend-icon="mdi-play"
            :loading="running === 'execute'"
            @click="command('execute')"
          >
            Execute
          </v-btn>
          <v-btn
            v-if="actions.confirmReview"
            color="primary"
            variant="tonal"
            prepend-icon="mdi-eye-check-outline"
            @click="decisionMode = 'review'"
          >
            Confirm review
          </v-btn>
          <v-btn
            v-if="actions.withdraw"
            variant="text"
            prepend-icon="mdi-undo-variant"
            :loading="running === 'withdraw'"
            @click="command('withdraw')"
          >
            Withdraw
          </v-btn>
        </div>
        <div
          v-if="actions.approve || actions.reject"
          class="cr-actions-decide"
        >
          <v-btn
            v-if="actions.reject"
            color="error"
            variant="flat"
            :size="smAndDown ? 'x-large' : 'large'"
            prepend-icon="mdi-close"
            class="cr-decide-btn"
            @click="decisionMode = 'reject'"
          >
            Reject
          </v-btn>
          <v-btn
            v-if="actions.approve"
            color="success"
            variant="flat"
            :size="smAndDown ? 'x-large' : 'large'"
            prepend-icon="mdi-check"
            class="cr-decide-btn"
            @click="decisionMode = 'approve'"
          >
            Approve
          </v-btn>
        </div>
      </div>
    </template>

    <ChangeRequestDecisionDialog
      :show="decisionMode !== null"
      :mode="decisionMode ?? 'approve'"
      :change-request="cr"
      :raise-to="actions.raiseTo"
      :risk-classes="store.riskClasses"
      :loading="running !== null"
      @canceled="decisionMode = null"
      @confirmed="onDecisionConfirmed"
    />
  </v-container>
</template>

<script setup lang="ts">
import {computed, onBeforeUnmount, ref, watch} from "vue";
import {useDisplay} from "vuetify";
import ServiceManagementClient from "@/api/service-management/service-management-client";
import type {ChangeRequest, DecisionRequest} from "@/api/service-management/client";
import ChangeRequestStateChip from "@/components/change_requests/ChangeRequestStateChip.vue";
import RiskClassChip from "@/components/change_requests/RiskClassChip.vue";
import RequesterLabel from "@/components/change_requests/RequesterLabel.vue";
import ChangeRequestDecisionDialog, {type DecisionMode} from "@/components/change_requests/ChangeRequestDecisionDialog.vue";
import {useChangeRequestCommands} from "@/components/change_requests/useChangeRequestCommands";
import {useChangeManagementStore} from "@/stores/changeManagementStore";
import {useUserStore} from "@/stores/userStore";
import {useResourceDevicesStore} from "@/stores/resourceDevicesStore";
import {
  approvalProgressText,
  availableActions,
  changeRequestActionIcon,
  diffLines,
  evidenceStatusColor,
  evidenceStatusIcon,
  formatChangeRequestDate,
  humanApprovalCount,
  isLink,
  shortId,
} from "@/utils/changeRequests";

const props = defineProps<{ changeRequestId: string }>();

const POLL_INTERVAL_MS = 5000;

const {smAndDown} = useDisplay();
const store = useChangeManagementStore();
const userStore = useUserStore();
const resourceDevicesStore = useResourceDevicesStore();
const {run, running, errorMessage} = useChangeRequestCommands();

const cr = ref<ChangeRequest | null>(null);
const loading = ref(false);
const error = ref<string | null>(null);
const decisionMode = ref<DecisionMode | null>(null);
let pollTimer: ReturnType<typeof setTimeout> | undefined;

const actions = computed(() =>
  availableActions(cr.value, store.permissions, userStore.userId, store.settings, store.riskClasses));
const hasActions = computed(() => {
  const a = actions.value;
  return a.submit || a.approve || a.reject || a.withdraw || a.execute || a.confirmReview;
});

const declaredByRequester = computed(() =>
  (cr.value?.changes ?? []).some((c) => (c as { recordedBy?: string }).recordedBy === 'REQUESTER'));

const resourceName = computed(() =>
  cr.value?.targetResourceId ? resourceDevicesStore.resourceById(cr.value.targetResourceId)?.hostname : undefined);

const viaText = computed(() => {
  const via = cr.value?.requestedVia;
  if (!via) return '';
  return [via.channel, via.agentName, via.clientId ? `client ${via.clientId}` : undefined].filter(Boolean).join(' · ');
});

function logColor(type?: string): string {
  switch (type) {
    case 'APPROVED': case 'AUTO_APPROVED': case 'APPROVAL_GIVEN': case 'SUCCEEDED': case 'REVIEW_CONFIRMED':
      return 'success';
    case 'REJECTED': case 'FAILED': case 'REVIEW_REVERTED':
      return 'error';
    case 'ESCALATED': case 'EMERGENCY_EXECUTED': case 'REVIEW_OVERDUE':
      return 'warning';
    case 'EXECUTING': case 'JOB_STARTED':
      return 'primary';
    default:
      return 'grey';
  }
}

function schedulePoll() {
  clearTimeout(pollTimer);
  // Follow a running execution until it is finished
  if (cr.value?.state === 'EXECUTING') {
    pollTimer = setTimeout(() => load(), POLL_INTERVAL_MS);
  }
}

async function load() {
  loading.value = true;
  try {
    cr.value = (await ServiceManagementClient.changeRequestsApi.getChangeRequest(props.changeRequestId)).data;
    error.value = null;
  } catch (e) {
    error.value = `Failed to load change request: ${errorMessage(e)}`;
  } finally {
    loading.value = false;
  }
  schedulePoll();
}

async function command(name: 'submit' | 'withdraw' | 'execute') {
  const result = await run(name, props.changeRequestId);
  if (result) {
    cr.value = result;
    schedulePoll();
  }
}

async function onDecisionConfirmed(decision: DecisionRequest) {
  const mode = decisionMode.value;
  if (!mode) return;
  const result = await run(mode, props.changeRequestId, decision);
  if (result) {
    decisionMode.value = null;
    cr.value = result;
    schedulePoll();
  } else {
    // e.g. the raised class closed it to agents: show the current state
    decisionMode.value = null;
    await load();
  }
}

watch(() => props.changeRequestId, async () => {
  cr.value = null;
  try {
    await store.load();
  } catch (e) {
    error.value = `Failed to load change management settings: ${errorMessage(e)}`;
  }
  await load();
}, {immediate: true});

onBeforeUnmount(() => clearTimeout(pollTimer));
</script>

<style scoped>
.cr-detail {
  max-width: 1400px;
}

.cr-detail--mobile {
  padding-left: 8px;
  padding-right: 8px;
  /* room for the action bar at the bottom */
  padding-bottom: 120px;
}

.cr-title {
  overflow-wrap: anywhere;
}

.cr-facts {
  display: grid;
  grid-template-columns: max-content minmax(0, 1fr);
  gap: 4px 16px;
  margin: 0;
}

.cr-facts dt {
  font-weight: 500;
  opacity: 0.7;
}

.cr-facts dd {
  margin: 0;
  min-width: 0;
  overflow-wrap: anywhere;
}

.cr-mono {
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  font-size: 0.85em;
}

.cr-break {
  overflow-wrap: anywhere;
  word-break: break-word;
}

.cr-prewrap {
  white-space: pre-wrap;
  overflow-wrap: anywhere;
}

.cr-reasons {
  margin: 0;
  padding-left: 1.2em;
}

.cr-changes :deep(table) {
  table-layout: fixed;
  width: 100%;
}

.cr-changes td {
  overflow-wrap: anywhere;
  vertical-align: top;
  padding-top: 4px !important;
  padding-bottom: 4px !important;
}

.cr-old {
  color: rgb(var(--v-theme-error));
}

.cr-new {
  color: rgb(var(--v-theme-success));
}

.cr-diff {
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  font-size: 0.8rem;
  line-height: 1.4;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
  margin: 0;
  padding: 8px;
  border-radius: 4px;
  background: rgba(var(--v-theme-on-surface), 0.04);
  max-height: 60vh;
  overflow-y: auto;
}

.cr-diff > span {
  display: block;
}

.cr-diff-add {
  background: rgba(var(--v-theme-success), 0.15);
}

.cr-diff-del {
  background: rgba(var(--v-theme-error), 0.15);
}

.cr-diff-hunk {
  color: rgb(var(--v-theme-info));
}

.cr-diff-meta {
  opacity: 0.6;
}

.cr-actions {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  padding: 12px 0;
}

.cr-actions-secondary,
.cr-actions-decide {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}

.cr-actions--mobile {
  position: fixed;
  left: 0;
  right: 0;
  bottom: 0;
  z-index: 1005;
  padding: 8px 12px calc(8px + env(safe-area-inset-bottom));
  background: rgb(var(--v-theme-surface));
  box-shadow: 0 -2px 8px rgba(0, 0, 0, 0.15);
  flex-direction: column;
  align-items: stretch;
}

.cr-actions--mobile .cr-actions-secondary {
  justify-content: center;
}

.cr-actions--mobile .cr-actions-decide {
  flex-wrap: nowrap;
}

.cr-actions--mobile .cr-decide-btn {
  flex: 1 1 0;
  min-width: 0;
}
</style>
