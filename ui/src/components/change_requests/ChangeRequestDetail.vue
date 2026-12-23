<template>
  <base-page-header
    :title="cr?.title || shortId(changeRequestId)"
    :text="cr ? summary : undefined"
    :back="{title: t('changes.title'), to: '/change-requests'}"
  >
    <template #status>
      <ChangeRequestStateChip
        v-if="cr"
        :state="cr.state"
      />
      <base-status-chip
        v-if="cr?.type && cr.type !== 'STANDARD'"
        :tone="cr.type === 'EMERGENCY' ? 'error' : 'neutral'"
        :text="t(cr.type === 'EMERGENCY' ? 'changes.emergency' : 'changes.system')"
      />
      <base-status-chip
        v-if="cr?.archived"
        icon="mdi-archive-outline"
        :text="t('changes.archived')"
      />
    </template>
  </base-page-header>

  <v-progress-linear
    v-if="loading && !cr"
    indeterminate
  />
  <v-alert
    v-if="error"
    type="error"
  >
    {{ error }}
  </v-alert>

  <template v-if="cr">
    <!-- The agent (or requester) wants more than the risk class allows without a person -->
    <v-alert
      v-if="(cr.escalationReasons ?? []).length > 0"
      type="warning"
      icon="mdi-alert-octagon"
      :title="t('changes.escalation')"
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
      icon="mdi-eye-check-outline"
      :title="t('changes.reviewTitle')"
    >
      {{ reviewText }}
    </v-alert>

    <v-alert
      v-if="cr.executionDetail"
      :type="cr.state === 'FAILED' ? 'error' : 'info'"
      :title="t('changes.execution')"
    >
      <div class="cr-prewrap">
        {{ cr.executionDetail }}
      </div>
    </v-alert>

    <div class="cr-layout">
      <base-material-card
        class="cr-layout__decision"
        :title="t('changes.decision')"
      >
        <div class="cr-section">
          <h3>{{ t('changes.risk') }}</h3>
          <RiskClassChip
            :level="cr.riskClass"
            :risk-classes="store.riskClasses"
          />
          <p class="text-muted">
            {{ store.riskClasses.find(riskClass => riskClass.level === cr!.riskClass)?.description }}
          </p>
        </div>

        <div
          v-if="(cr.evidence ?? []).length > 0"
          class="cr-section"
        >
          <h3>{{ t('changes.evidence') }}</h3>
          <div
            v-for="(evidence, index) in cr.evidence"
            :key="index"
            class="cr-entry"
          >
            <base-status-chip
              :tone="evidenceStatusTone(evidence.status)"
              :text="t(`changes.evidenceState.${evidence.status ?? 'UNKNOWN'}`)"
            />
            <div>
              {{ evidenceType(evidence.type) }}
              <div class="text-muted">
                {{ evidence.summary }}
              </div>
              <span
                v-if="evidence.ref && !isLink(evidence.ref)"
                class="mono text-muted"
              >{{ evidence.ref }}</span>
            </div>
            <v-btn
              v-if="isLink(evidence.ref)"
              :href="evidence.ref"
              target="_blank"
              rel="noreferrer noopener"
              icon="mdi-open-in-new"
              variant="text"
              size="small"
              :title="evidence.ref"
              :aria-label="t('changes.openEvidence', {type: evidenceType(evidence.type)})"
            />
          </div>
        </div>

        <div class="cr-section">
          <h3>{{ t('changes.approvals') }}</h3>
          <p>{{ approvalProgressText(cr) }}</p>
          <v-progress-linear
            v-if="(cr.requiredApprovals ?? 0) > 0"
            :model-value="Math.min(100, 100 * humanApprovalCount(cr) / (cr.requiredApprovals ?? 1))"
            color="success"
            height="6"
            rounded
          />
          <div
            v-for="(approval, index) in cr.approvals"
            :key="index"
            class="cr-entry"
          >
            <base-status-chip
              :tone="approval.decision === 'APPROVED' ? 'success' : 'error'"
              :text="t(approval.decision === 'APPROVED' ? 'changes.state.APPROVED' : 'changes.state.REJECTED')"
            />
            <div>
              {{ approval.approverType === 'POLICY' ? `${t('changes.policy')}: ` : '' }}{{ approval.approverName || approval.approverRef }}
              <div class="text-muted">
                {{ formatDateTime(approval.decidedAt) }}{{ approval.comment ? ` · ${approval.comment}` : '' }}
              </div>
            </div>
          </div>
          <p
            v-if="(cr.approvals ?? []).length === 0 && (cr.requiredApprovals ?? 0) > 0"
            class="text-muted"
          >
            {{ t('changes.noDecisions') }}
          </p>
          <base-blocked-hint
            v-if="blockedText"
            show
            class="mt-2"
            :text="blockedText"
          />
        </div>

        <!-- On phones fixed above the bottom bar, so the decision is always in reach -->
        <div
          v-if="hasActions"
          class="cr-actions"
          :class="{'cr-actions--mobile': mobile}"
        >
          <v-btn
            v-if="actions.approve"
            color="success"
            prepend-icon="mdi-check"
            @click="decisionMode = 'approve'"
          >
            {{ t('changes.command.approve') }}
          </v-btn>
          <v-btn
            v-if="actions.reject"
            color="error"
            prepend-icon="mdi-close"
            @click="decisionMode = 'reject'"
          >
            {{ t('changes.command.reject') }}
          </v-btn>
          <v-btn
            v-if="actions.submit"
            color="primary"
            prepend-icon="mdi-send"
            :loading="running === 'submit'"
            @click="command('submit')"
          >
            {{ t('changes.command.submit') }}
          </v-btn>
          <v-btn
            v-if="actions.execute"
            color="primary"
            prepend-icon="mdi-play"
            :loading="running === 'execute'"
            @click="command('execute')"
          >
            {{ t('changes.command.execute') }}
          </v-btn>
          <v-btn
            v-if="actions.confirmReview"
            color="primary"
            prepend-icon="mdi-eye-check-outline"
            @click="decisionMode = 'review'"
          >
            {{ t('changes.command.review') }}
          </v-btn>
          <v-btn
            v-if="actions.withdraw"
            prepend-icon="mdi-undo-variant"
            :loading="running === 'withdraw'"
            @click="command('withdraw')"
          >
            {{ t('changes.command.withdraw') }}
          </v-btn>
        </div>
      </base-material-card>

      <div class="cr-layout__main">
        <base-material-card :title="t('changes.whatChanges')">
          <div class="cr-section">
            <p>{{ summary }}</p>
            <p
              v-if="hasReportedChanges"
              class="text-muted"
            >
              {{ t('changes.reportedHint') }}
            </p>
          </div>
          <v-table
            v-if="(cr.changes ?? []).length > 0"
            class="slm-stack cr-changes"
          >
            <thead>
              <tr>
                <th>{{ t('changes.setting') }}</th>
                <th>{{ t('changes.before') }}</th>
                <th>{{ t('changes.after') }}</th>
              </tr>
            </thead>
            <tbody>
              <tr
                v-for="(change, index) in cr.changes"
                :key="index"
              >
                <td class="mono">
                  {{ names.changedName(change.key) }}
                  <base-status-chip
                    v-if="change.recordedBy === 'REQUESTER'"
                    icon="mdi-account-voice"
                    :text="t('changes.reported')"
                  />
                </td>
                <td
                  class="mono text-muted"
                  :data-label="t('changes.before')"
                >
                  {{ names.changedValue(cr, change.oldValue) }}
                </td>
                <td
                  class="mono"
                  :data-label="t('changes.after')"
                >
                  <strong>{{ names.changedValue(cr, change.newValue) }}</strong>
                </td>
              </tr>
            </tbody>
          </v-table>
          <div class="cr-section">
            <h3>{{ t('changes.why') }}</h3>
            <p class="cr-prewrap">
              {{ cr.description || t('changes.noReason') }}
            </p>
          </div>
          <div
            v-if="cr.diffText || cr.diffRef"
            class="cr-section"
          >
            <h3>{{ t('changes.diff') }}</h3>
            <a
              v-if="isLink(cr.diffRef)"
              class="cr-break"
              :href="cr.diffRef"
              target="_blank"
              rel="noreferrer noopener"
            >{{ cr.diffRef }}</a>
            <span
              v-else-if="cr.diffRef"
              class="mono cr-break"
            >{{ cr.diffRef }}</span>
            <pre
              v-if="cr.diffText"
              class="cr-diff"
            ><span
              v-for="(line, index) in diffLines(cr.diffText)"
              :key="index"
              :class="`cr-diff-${line.kind}`"
            >{{ line.text }}
</span></pre>
          </div>
        </base-material-card>

        <base-material-card :title="t('changes.details')">
          <dl class="cr-facts">
            <dt>{{ t('changes.requester') }}</dt>
            <dd>
              <RequesterLabel :requester="cr.requester" />
              <span
                v-if="cr.requester?.type === 'AGENT'"
                class="text-muted"
              > ({{ t('changes.agent') }})</span>
            </dd>

            <template v-if="viaText">
              <dt>{{ t('changes.via') }}</dt>
              <dd>{{ viaText }}</dd>
            </template>

            <template v-if="cr.trigger?.type || cr.trigger?.ref">
              <dt>{{ t('changes.trigger') }}</dt>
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
              <dt>{{ t('changes.model') }}</dt>
              <dd>
                {{ [cr.model?.name, cr.model?.version].filter(Boolean).join(' ') }}
                <span
                  v-if="cr.model?.hash"
                  class="mono text-muted"
                > ({{ cr.model?.hash }})</span>
              </dd>
            </template>

            <template v-if="names.targetId(cr)">
              <dt>{{ t('changes.column.target') }}</dt>
              <dd><TargetLabel :resource-id="names.targetId(cr)" /></dd>
            </template>

            <template v-if="cr.targetServiceInstanceId || offering">
              <dt>{{ t('changes.service') }}</dt>
              <dd>
                {{ offering?.name }}
                <router-link
                  v-if="cr.targetServiceInstanceId"
                  class="mono"
                  :to="`/services/instances?service=${cr.targetServiceInstanceId}`"
                >
                  {{ cr.targetServiceInstanceId }}
                </router-link>
              </dd>
            </template>

            <template
              v-for="[key, date] in dates"
              :key="key"
            >
              <dt>{{ t(`changes.${key}`) }}</dt>
              <dd>{{ formatDateTime(date) }}</dd>
            </template>

            <template v-if="(cr.jobIds ?? []).length > 0">
              <dt>{{ t('changes.jobs') }}</dt>
              <dd>
                <router-link
                  v-for="jobId in cr.jobIds"
                  :key="jobId"
                  class="d-block"
                  :title="jobId"
                  :to="`/jobs/${jobId}`"
                >
                  {{ t('changes.job', {id: shortId(jobId)}) }}
                </router-link>
              </dd>
            </template>
          </dl>
        </base-material-card>

        <base-material-card
          v-if="(cr.log ?? []).length > 0"
          :title="t('changes.history')"
        >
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
              <strong>{{ entry.type ? t(`changes.event.${entry.type}`) : '' }}</strong>
              <span class="text-muted"> · {{ entry.actor }} · {{ formatDateTime(entry.occurredAt) }}</span>
              <div
                v-if="entry.message"
                class="cr-prewrap"
              >
                {{ entry.message }}
              </div>
            </v-timeline-item>
          </v-timeline>
        </base-material-card>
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
</template>

<script setup lang="ts">
import {computed, onBeforeUnmount, ref, watch} from "vue";
import {useI18n} from "vue-i18n";
import {useBreakpoints} from "@/app/useBreakpoints";
import ServiceManagementClient from "@/api/service-management/service-management-client";
import type {ChangeRequest, DecisionRequest} from "@/api/service-management/client";
import ChangeRequestStateChip from "@/components/change_requests/ChangeRequestStateChip.vue";
import RiskClassChip from "@/components/change_requests/RiskClassChip.vue";
import RequesterLabel from "@/components/change_requests/RequesterLabel.vue";
import ChangeRequestDecisionDialog, {type DecisionMode} from "@/components/change_requests/ChangeRequestDecisionDialog.vue";
import {useChangeRequestCommands} from "@/components/change_requests/useChangeRequestCommands";
import {useChangeRequestNames} from "@/components/change_requests/useChangeRequestNames";
import TargetLabel from "@/components/services/TargetLabel.vue";
import {useChangeManagementStore} from "@/stores/changeManagementStore";
import {useUserStore} from "@/stores/userStore";
import {
  approvalProgressText,
  availableActions,
  decisionBlocker,
  diffLines,
  evidenceStatusTone,
  humanApprovalCount,
  isLink,
  shortId,
} from "@/utils/changeRequests";
import {formatDateTime} from "@/utils/dateUtils";

const props = defineProps<{ changeRequestId: string }>();

const POLL_INTERVAL_MS = 5000;

const {t, te} = useI18n();
const {mobile} = useBreakpoints();
const store = useChangeManagementStore();
const userStore = useUserStore();
const names = useChangeRequestNames();
const {run, running, errorMessage} = useChangeRequestCommands();

const cr = ref<ChangeRequest | null>(null);
const loading = ref(false);
const error = ref<string | null>(null);
const decisionMode = ref<DecisionMode | null>(null);
let pollTimer: ReturnType<typeof setTimeout> | undefined;

const actions = computed(() =>
  availableActions(cr.value, store.permissions, userStore.userId, store.settings, store.riskClasses));
const evidenceType = (type?: string) =>
  type && te(`changes.evidenceType.${type}`) ? t(`changes.evidenceType.${type}`) : type ?? '';
const blockedText = computed(() => {
  const reason = decisionBlocker(cr.value, store.permissions, userStore.userId);
  if (!reason) return undefined;
  // The rules are only sent to admins, operators and approvers
  const rule = store.riskClasses.find(riskClass => riskClass.level === cr.value?.riskClass);
  const approvers = [...(rule?.approverRoles ?? []), ...(rule?.approverGroups ?? [])];
  return [
    t(`changes.blocked.${reason}`),
    approvers.length > 0 ? t('changes.blocked.approvers', {names: approvers.join(', ')}) : '',
  ].filter(Boolean).join(' ');
});
const reviewText = computed(() => {
  const key = cr.value?.type === 'EMERGENCY' ? 'changes.reviewEmergency' : 'changes.review';
  const due = cr.value?.reviewDueAt;
  return due ? t(`${key}Due`, {date: formatDateTime(due)}) : t(`${key}Text`);
});
const hasActions = computed(() => {
  const a = actions.value;
  return a.submit || a.approve || a.reject || a.withdraw || a.execute || a.confirmReview;
});

const summary = computed(() => cr.value ? names.summary(cr.value) : '');
/** Values stated by the requester or the device, which the SLM has not verified. */
const hasReportedChanges = computed(() => (cr.value?.changes ?? []).some(change => change.recordedBy === 'REQUESTER'));
const offering = computed(() => cr.value ? names.offering(cr.value) : undefined);
const dates = computed(() => ([
  ['created', cr.value?.createdAt], ['submitted', cr.value?.submittedAt],
  ['decided', cr.value?.decidedAt], ['finished', cr.value?.finishedAt],
] as const).filter(([, date]) => date));

const viaText = computed(() => {
  const via = cr.value?.requestedVia;
  if (!via) return '';
  return [via.channel, via.agentName, via.clientId ? t('changes.client', {id: via.clientId}) : undefined].filter(Boolean).join(' · ');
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
      return 'info';
    default:
      return 'muted';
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
    error.value = t('changes.loadOneFailed', {reason: errorMessage(e)});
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
  names.load();
  try {
    await store.load();
  } catch (e) {
    error.value = t('changes.settingsFailed', {reason: errorMessage(e)});
  }
  await load();
}, {immediate: true});

onBeforeUnmount(() => clearTimeout(pollTimer));
</script>

<style scoped lang="scss">
.cr-layout {
  display: grid;
  gap: var(--slm-gap);
  align-items: start;
  grid-template-columns: minmax(0, 3fr) minmax(0, 2fr);

  &__main { min-width: 0; grid-column: 1; grid-row: 1; }
  &__decision { grid-column: 2; }

  // One column: the decision comes first
  @media (max-width: 1100px) {
    grid-template-columns: minmax(0, 1fr);

    &__main { grid-row: auto; }
    &__decision { grid-column: 1; }
  }
}

.cr-section {
  display: grid;
  gap: 8px;
  justify-items: start;
  padding: 14px 0;

  &:first-child { padding-top: 0; }
  &:last-child { padding-bottom: 0; }
  & + & { border-top: 1px solid rgb(var(--v-theme-line)); }

  h3 { margin: 0; font-size: 14px; font-weight: 600; color: rgb(var(--v-theme-heading)); }
  p { margin: 0; }
}

.cr-entry {
  display: grid;
  grid-template-columns: max-content minmax(0, 1fr) auto;
  gap: 10px;
  align-items: start;
  width: 100%;
  overflow-wrap: anywhere;
}

.cr-facts {
  display: grid;
  grid-template-columns: max-content minmax(0, 1fr);
  gap: 8px 20px;
  margin: 0;

  dt { color: rgb(var(--v-theme-muted)); }
  dd { margin: 0; overflow-wrap: anywhere; }
}

.cr-break { overflow-wrap: anywhere; }

.cr-prewrap {
  white-space: pre-wrap;
  overflow-wrap: anywhere;
}

.cr-reasons {
  margin: 0;
  padding-left: 1.2em;
}

.cr-changes.v-table { margin-block: 0; }
.cr-changes td { overflow-wrap: anywhere; }
.cr-changes td:first-child { white-space: nowrap; }

.cr-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 10px;
  padding-top: 14px;
  border-top: 1px solid rgb(var(--v-theme-line));

  &--mobile {
    position: fixed;
    right: 0;
    bottom: calc(60px + env(safe-area-inset-bottom));
    left: 0;
    z-index: 1003;
    padding: 10px 16px;
    background: rgb(var(--v-theme-surface));

    .v-btn { flex: 1 1 auto; }
  }
}

.cr-diff {
  width: 100%;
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
</style>
