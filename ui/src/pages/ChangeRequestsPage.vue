<template>
  <base-page-header
    id="change-requests"
    :title="t('changes.title')"
    :text="approver && loaded ? t('changes.waitingCount', {n: awaiting}, awaiting) : t('changes.text')"
  />

  <v-alert
    v-if="error"
    type="error"
  >
    {{ error }}
  </v-alert>

  <v-card>
    <div class="cr-filters">
      <v-text-field
        v-model="search"
        class="cr-filters__search"
        :label="t('changes.search')"
        prepend-inner-icon="mdi-magnify"
        density="compact"
        clearable
        hide-details
      />
      <v-select
        v-model="stateFilter"
        class="cr-filters__state"
        :items="states"
        :label="t('changes.stateFilter')"
        multiple
        density="compact"
        clearable
        hide-details
      >
        <template #selection="{ item, index }">
          <span
            v-if="index === 0"
            class="text-truncate"
          >
            {{ item.title }}{{ stateFilter.length > 1 ? ` +${stateFilter.length - 1}` : '' }}
          </span>
        </template>
      </v-select>
      <v-btn
        v-if="approver"
        :color="awaitingMyDecision ? 'secondary' : undefined"
        prepend-icon="mdi-gavel"
        :aria-pressed="awaitingMyDecision"
        @click="awaitingMyDecision = !awaitingMyDecision"
      >
        {{ t('changes.myDecision') }}
      </v-btn>
      <v-btn
        :color="includeArchived ? 'secondary' : undefined"
        prepend-icon="mdi-archive-outline"
        :aria-pressed="includeArchived"
        @click="includeArchived = !includeArchived"
      >
        {{ t('changes.includeArchived') }}
      </v-btn>
      <v-spacer />
      <v-btn
        icon="mdi-refresh"
        variant="text"
        :title="t('changes.reload')"
        :aria-label="t('changes.reload')"
        :loading="loading"
        @click="loadChangeRequests"
      />
    </div>

    <v-data-table
      id="table-change-requests"
      v-model:sort-by="sortBy"
      class="slm-stack"
      :headers="headers"
      :items="rows"
      :items-per-page="25"
      item-value="id"
      :loading="loading"
      :row-props="{class: 'cr-row'}"
      @click:row="(_event: unknown, row: { item: Row }) => openChangeRequest(row.item)"
    >
      <template #item.title="{ item }">
        <div class="d-flex flex-wrap align-center ga-2">
          <router-link
            class="cr-title"
            :to="`/change-requests/${item.id}`"
            @click.stop
          >
            {{ item.title || shortId(item.id) }}
          </router-link>
          <base-status-chip
            v-if="awaitsMyDecision(item, store.permissions, userId)"
            tone="info"
            icon="mdi-gavel"
            :text="t('changes.awaitsYou')"
          />
          <base-status-chip
            v-if="(item.escalationReasons ?? []).length > 0"
            tone="error"
            icon="mdi-alert"
            :text="t('changes.escalated')"
          />
          <base-status-chip
            v-if="item.type === 'EMERGENCY'"
            tone="error"
            icon="mdi-alarm-light-outline"
            :text="t('changes.emergency')"
          />
          <base-status-chip
            v-if="item.archived"
            icon="mdi-archive-outline"
            :text="t('changes.archived')"
          />
        </div>
        <span class="text-muted">
          <v-icon
            :icon="changeRequestActionIcon(item.action)"
            size="small"
          />
          {{ item.action ? t(`changes.action.${item.action}`) : '' }}
        </span>
      </template>

      <template #item.target="{ item }">
        <TargetLabel :resource-id="names.targetId(item)" />
      </template>

      <template #item.riskClass="{ item }">
        <RiskClassChip
          :level="item.riskClass"
          :risk-classes="store.riskClasses"
        />
      </template>

      <template #item.state="{ item }">
        <ChangeRequestStateChip :state="item.state" />
      </template>

      <template #item.requesterName="{ item }">
        <RequesterLabel :requester="item.requester" />
      </template>

      <template #item.createdAt="{ item }">
        <span class="text-no-wrap">{{ formatDateTime(item.createdAt) }}</span>
      </template>

      <template #item.actions="{ item }">
        <RowActionsMenu
          :items="rowActions(item)"
          :tooltip="t('changes.column.actions')"
        />
      </template>

      <template #no-data>
        <div class="py-8">
          <strong>{{ t('changes.empty') }}</strong>
          <p class="text-muted my-1">
            {{ t(filtered ? 'changes.emptyFilter' : 'changes.emptyText') }}
          </p>
          <v-btn
            v-if="filtered"
            class="mt-2"
            @click="resetFilter"
          >
            {{ t('changes.resetFilter') }}
          </v-btn>
        </div>
      </template>
    </v-data-table>
  </v-card>

  <ChangeRequestDecisionDialog
    :show="decision !== null"
    :mode="decision?.mode ?? 'approve'"
    :change-request="decision?.changeRequest"
    :raise-to="decision?.raiseTo"
    :risk-classes="store.riskClasses"
    :loading="running !== null"
    @canceled="decision = null"
    @confirmed="onDecisionConfirmed"
  />
</template>

<script setup lang="ts">
import {computed, onMounted, ref, watch} from "vue";
import {useI18n} from "vue-i18n";
import {useRouter} from "vue-router";
import ServiceManagementClient from "@/api/service-management/service-management-client";
import type {ChangeRequest, ChangeRequestState, DecisionRequest} from "@/api/service-management/client";
import {useBreakpoints} from "@/app/useBreakpoints";
import RowActionsMenu from "@/components/tables/RowActionsMenu.vue";
import type {RowAction} from "@/components/tables/rowActions";
import TargetLabel from "@/components/services/TargetLabel.vue";
import ChangeRequestStateChip from "@/components/change_requests/ChangeRequestStateChip.vue";
import RiskClassChip from "@/components/change_requests/RiskClassChip.vue";
import RequesterLabel from "@/components/change_requests/RequesterLabel.vue";
import ChangeRequestDecisionDialog, {type DecisionMode} from "@/components/change_requests/ChangeRequestDecisionDialog.vue";
import {useChangeRequestCommands} from "@/components/change_requests/useChangeRequestCommands";
import {useChangeRequestNames} from "@/components/change_requests/useChangeRequestNames";
import {useChangeManagementStore} from "@/stores/changeManagementStore";
import {useUserStore} from "@/stores/userStore";
import {
  availableActions,
  awaitsMyDecision,
  CHANGE_REQUEST_STATES,
  changeRequestActionIcon,
  isApprover,
  isFinalState,
  OPEN_STATES,
  shortId,
} from "@/utils/changeRequests";
import {formatDateTime} from "@/utils/dateUtils";

/** The columns are sorted and searched by these texts. */
type Row = ChangeRequest & { target: string, requesterName: string };

const {t} = useI18n();
const {mobile, narrow} = useBreakpoints();
const router = useRouter();
const store = useChangeManagementStore();
const userStore = useUserStore();
const names = useChangeRequestNames();
const {run, archive, running, errorMessage} = useChangeRequestCommands();

const search = ref('');
const stateFilter = ref<string[]>([...OPEN_STATES]);
const awaitingMyDecision = ref(false);
const includeArchived = ref(false);
const sortBy = ref([{key: 'createdAt', order: 'desc' as const}]);

const changeRequests = ref<ChangeRequest[]>([]);
const loading = ref(false);
const loaded = ref(false);
const error = ref<string | null>(null);
const decision = ref<{ mode: DecisionMode, changeRequest: ChangeRequest, raiseTo: number[] } | null>(null);

const userId = computed(() => userStore.userId);
const approver = computed(() => isApprover(store.permissions));
const awaiting = computed(() => changeRequests.value.filter(cr => awaitsMyDecision(cr, store.permissions, userId.value)).length);
const states = computed(() => CHANGE_REQUEST_STATES.map(value => ({value, title: t(`changes.state.${value}`)})));
const filtered = computed(() => !!search.value || stateFilter.value.length > 0 || awaitingMyDecision.value);

const rows = computed<Row[]>(() => {
  const text = (search.value ?? '').trim().toLowerCase();
  return changeRequests.value
    .map(cr => ({
      ...cr,
      target: names.targetName(names.targetId(cr)),
      requesterName: cr.requester?.name || cr.requester?.subject || '',
    }))
    .filter(row => !text || [row.title, row.target, row.requesterName, row.id, row.targetServiceInstanceId]
      .some(value => value?.toLowerCase().includes(text)));
});

const headers = computed(() => [
  column('title'),
  column('target'),
  column('riskClass'),
  column('state'),
  // Tablets have no room for it; the details show it
  ...(narrow.value && !mobile.value ? [] : [column('requesterName', 'requester')]),
  column('createdAt'),
  {title: '', key: 'actions', sortable: false, align: 'end' as const},
]);

function column(key: string, text = key) {
  const title = t(`changes.column.${text}`);
  return {title, key, cellProps: {'data-label': key === 'title' ? undefined : title}};
}

function resetFilter() {
  search.value = '';
  stateFilter.value = [];
  awaitingMyDecision.value = false;
}

async function loadChangeRequests() {
  loading.value = true;
  error.value = null;
  try {
    const state = stateFilter.value.length > 0 ? new Set(stateFilter.value as ChangeRequestState[]) : undefined;
    const response = await ServiceManagementClient.changeRequestsApi.getChangeRequests(
      state, undefined, awaitingMyDecision.value, includeArchived.value);
    changeRequests.value = response.data ?? [];
    loaded.value = true;
  } catch (e) {
    error.value = t('changes.loadFailed', {reason: errorMessage(e)});
    changeRequests.value = [];
  } finally {
    loading.value = false;
  }
}

function openChangeRequest(cr: ChangeRequest) {
  router.push(`/change-requests/${cr.id}`);
}

async function command(cr: ChangeRequest, name: 'submit' | 'withdraw' | 'execute') {
  if (await run(name, cr.id!)) {
    await loadChangeRequests();
  }
}

async function onDecisionConfirmed(decisionRequest: DecisionRequest) {
  const current = decision.value;
  if (!current) return;
  if (await run(current.mode, current.changeRequest.id!, decisionRequest)) {
    decision.value = null;
    await loadChangeRequests();
  }
}

async function onArchive(cr: ChangeRequest) {
  if (await archive([cr.id!])) {
    await loadChangeRequests();
  }
}

function rowActions(cr: ChangeRequest): RowAction[] {
  const actions = availableActions(cr, store.permissions, userId.value, store.settings, store.riskClasses);
  const title = (key: string) => t(`changes.command.${key}`);
  return [
    {key: 'open', title: title('open'), icon: 'mdi-open-in-app', onClick: () => openChangeRequest(cr)},
    {key: 'approve', title: title('approve'), icon: 'mdi-check', color: 'success', hidden: !actions.approve,
      onClick: () => { decision.value = {mode: 'approve', changeRequest: cr, raiseTo: actions.raiseTo}; }},
    {key: 'reject', title: title('reject'), icon: 'mdi-close', color: 'error', hidden: !actions.reject,
      onClick: () => { decision.value = {mode: 'reject', changeRequest: cr, raiseTo: []}; }},
    {key: 'review', title: title('review'), icon: 'mdi-eye-check-outline', hidden: !actions.confirmReview,
      onClick: () => { decision.value = {mode: 'review', changeRequest: cr, raiseTo: []}; }},
    {key: 'submit', title: title('submit'), icon: 'mdi-send', hidden: !actions.submit, onClick: () => command(cr, 'submit')},
    {key: 'execute', title: title('execute'), icon: 'mdi-play', color: 'secondary', hidden: !actions.execute,
      onClick: () => command(cr, 'execute')},
    {key: 'withdraw', title: title('withdraw'), icon: 'mdi-undo-variant', hidden: !actions.withdraw,
      onClick: () => command(cr, 'withdraw')},
    {key: 'archive', title: title('archive'), icon: 'mdi-archive-arrow-down-outline',
      hidden: !store.permissions?.admin || cr.archived || !isFinalState(cr.state), onClick: () => onArchive(cr)},
  ];
}

watch([stateFilter, awaitingMyDecision, includeArchived], () => loadChangeRequests());

onMounted(async () => {
  names.load();
  try {
    await store.load();
  } catch (e) {
    error.value = t('changes.settingsFailed', {reason: errorMessage(e)});
  }
  await loadChangeRequests();
  // Approvers start with their queue if something waits there; the watcher loads it
  if (approver.value && awaiting.value > 0) {
    awaitingMyDecision.value = true;
  }
});
</script>

<style scoped lang="scss">
.cr-filters {
  display: flex;
  flex-wrap: wrap;
  gap: 10px;
  align-items: center;
  padding: 16px;

  &__search { flex: 2 1 240px; max-width: 420px; }
  &__state { flex: 1 1 200px; max-width: 280px; }
}

.cr-title {
  font-weight: 600;
  text-decoration: none;
  overflow-wrap: anywhere;
}

:deep(.cr-row) { cursor: pointer; }
</style>
