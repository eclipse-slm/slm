<template>
  <v-container
    id="change-requests"
    fluid
  >
    <base-material-card>
      <template #heading>
        <overview-heading text="Change Requests" />
      </template>

      <div class="cr-filters">
        <v-select
          v-model="stateFilter"
          :items="states"
          label="State"
          multiple
          chips
          closable-chips
          clearable
          density="compact"
          variant="outlined"
          hide-details
          class="cr-filter-state"
        />
        <v-switch
          v-model="awaitingMyDecision"
          label="Awaiting my decision"
          color="primary"
          density="compact"
          hide-details
          :disabled="!approver"
        />
        <v-switch
          v-model="includeArchived"
          label="Archived"
          color="primary"
          density="compact"
          hide-details
        />
        <v-btn
          icon="mdi-refresh"
          variant="text"
          title="Reload"
          aria-label="Reload"
          :loading="loading"
          @click="loadChangeRequests"
        />
      </div>

      <v-alert
        v-if="error"
        type="error"
        variant="tonal"
        class="mb-2"
      >
        {{ error }}
      </v-alert>

      <!-- Phones: one compact card per request instead of the stacked table rows -->
      <div
        v-if="smAndDown"
        class="cr-cards"
      >
        <v-progress-linear
          v-if="loading"
          indeterminate
          color="primary"
        />
        <div
          v-if="!loading && changeRequests.length === 0"
          class="text-medium-emphasis pa-4 text-center"
        >
          No change requests
        </div>
        <v-card
          v-for="item in changeRequests"
          :key="item.id"
          variant="outlined"
          class="cr-card"
          @click="openChangeRequest(item)"
        >
          <div class="d-flex align-start">
            <div class="flex-grow-1 cr-card-body">
              <div class="d-flex align-center flex-wrap ga-1 mb-1">
                <v-icon
                  v-if="awaitsMyDecision(item, store.permissions, userId)"
                  icon="mdi-gavel"
                  color="warning"
                  size="small"
                  title="Awaiting your decision"
                />
                <v-icon
                  v-if="(item.escalationReasons ?? []).length > 0"
                  icon="mdi-alert"
                  color="error"
                  size="small"
                  title="Escalated"
                />
                <span class="font-weight-medium cr-card-title">{{ item.title || shortId(item.id) }}</span>
              </div>
              <div class="d-flex flex-wrap ga-1 mb-1">
                <change-request-state-chip :state="item.state" />
                <risk-class-chip
                  :level="item.riskClass"
                  :risk-classes="store.riskClasses"
                />
                <v-chip
                  size="small"
                  variant="outlined"
                  :prepend-icon="changeRequestActionIcon(item.action)"
                >
                  {{ item.action }}
                </v-chip>
                <v-chip
                  v-if="item.type === 'EMERGENCY'"
                  color="error"
                  size="small"
                  variant="flat"
                >
                  EMERGENCY
                </v-chip>
              </div>
              <div class="text-body-small text-medium-emphasis">
                <requester-label :requester="item.requester" />
                · {{ formatChangeRequestDate(item.createdAt) }} · {{ targetText(item) }}
              </div>
            </div>
            <RowActionsMenu :items="rowActions(item)" />
          </div>
        </v-card>
      </div>

      <v-data-table
        v-else
        id="table-change-requests"
        v-model:sort-by="sortBy"
        :headers="headers"
        :items="changeRequests"
        item-value="id"
        :loading="loading"
        hover
        no-data-text="No change requests"
        @click:row="(_event: unknown, row: { item: ChangeRequest }) => openChangeRequest(row.item)"
      >
        <template #item.title="{ item }">
          <div class="d-flex align-center ga-1">
            <v-icon
              v-if="awaitsMyDecision(item, store.permissions, userId)"
              icon="mdi-gavel"
              color="warning"
              size="small"
              title="Awaiting your decision"
            />
            <v-icon
              v-if="(item.escalationReasons ?? []).length > 0"
              icon="mdi-alert"
              color="error"
              size="small"
              title="Escalated"
            />
            <router-link
              :to="`/change-requests/${item.id}`"
              @click.stop
            >
              {{ item.title || shortId(item.id) }}
            </router-link>
            <v-chip
              v-if="item.type === 'EMERGENCY'"
              color="error"
              size="x-small"
              variant="flat"
            >
              EMERGENCY
            </v-chip>
          </div>
        </template>

        <template #item.action="{ item }">
          <span class="text-no-wrap">
            <v-icon
              :icon="changeRequestActionIcon(item.action)"
              size="small"
            />
            {{ item.action }}
          </span>
        </template>

        <template #item.target="{ item }">
          {{ targetText(item) }}
        </template>

        <template #item.riskClass="{ item }">
          <risk-class-chip
            :level="item.riskClass"
            :risk-classes="store.riskClasses"
          />
        </template>

        <template #item.state="{ item }">
          <change-request-state-chip :state="item.state" />
        </template>

        <template #item.requester="{ item }">
          <requester-label :requester="item.requester" />
        </template>

        <template #item.createdAt="{ item }">
          <span class="text-no-wrap">{{ formatChangeRequestDate(item.createdAt) }}</span>
        </template>

        <template #item.actions="{ item }">
          <RowActionsMenu :items="rowActions(item)" />
        </template>
      </v-data-table>
    </base-material-card>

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
  </v-container>
</template>

<script setup lang="ts">
import {computed, onMounted, ref, watch} from "vue";
import {useRouter} from "vue-router";
import {useDisplay} from "vuetify";
import ServiceManagementClient from "@/api/service-management/service-management-client";
import type {ChangeRequest, ChangeRequestState, DecisionRequest} from "@/api/service-management/client";
import OverviewHeading from "@/components/base/OverviewHeading.vue";
import RowActionsMenu from "@/components/tables/RowActionsMenu.vue";
import type {RowAction} from "@/components/tables/rowActions";
import ChangeRequestStateChip from "@/components/change_requests/ChangeRequestStateChip.vue";
import RiskClassChip from "@/components/change_requests/RiskClassChip.vue";
import RequesterLabel from "@/components/change_requests/RequesterLabel.vue";
import ChangeRequestDecisionDialog, {type DecisionMode} from "@/components/change_requests/ChangeRequestDecisionDialog.vue";
import {useChangeRequestCommands} from "@/components/change_requests/useChangeRequestCommands";
import {useChangeManagementStore} from "@/stores/changeManagementStore";
import {useUserStore} from "@/stores/userStore";
import {useResourceDevicesStore} from "@/stores/resourceDevicesStore";
import {
  availableActions,
  awaitsMyDecision,
  CHANGE_REQUEST_STATES,
  changeRequestActionIcon,
  changeRequestTarget,
  formatChangeRequestDate,
  isApprover,
  isFinalState,
  OPEN_STATES,
  shortId,
} from "@/utils/changeRequests";

const router = useRouter();
const {smAndDown} = useDisplay();
const store = useChangeManagementStore();
const userStore = useUserStore();
const resourceDevicesStore = useResourceDevicesStore();
const {run, archive, running, errorMessage} = useChangeRequestCommands();

const states: string[] = [...CHANGE_REQUEST_STATES];
const stateFilter = ref<string[]>([...OPEN_STATES]);
const awaitingMyDecision = ref(false);
const includeArchived = ref(false);
const sortBy = ref([{key: 'createdAt', order: 'desc' as const}]);

const changeRequests = ref<ChangeRequest[]>([]);
const loading = ref(false);
const error = ref<string | null>(null);

const decision = ref<{ mode: DecisionMode, changeRequest: ChangeRequest, raiseTo: number[] } | null>(null);

const userId = computed(() => userStore.userId);
const approver = computed(() => isApprover(store.permissions));

const headers = [
  {title: 'Title', key: 'title'},
  {title: 'Action', key: 'action'},
  {title: 'Target', key: 'target', sortable: false},
  {title: 'Risk class', key: 'riskClass'},
  {title: 'State', key: 'state'},
  {title: 'Requester', key: 'requester', sortable: false},
  {title: 'Created', key: 'createdAt'},
  {title: '', key: 'actions', sortable: false, align: 'center' as const},
];

function targetText(cr: ChangeRequest): string {
  return changeRequestTarget(cr, id => resourceDevicesStore.resourceById(id)?.hostname ?? undefined);
}

async function loadChangeRequests() {
  loading.value = true;
  error.value = null;
  try {
    const state = stateFilter.value.length > 0 ? new Set(stateFilter.value as ChangeRequestState[]) : undefined;
    const response = await ServiceManagementClient.changeRequestsApi.getChangeRequests(
      state, undefined, awaitingMyDecision.value, includeArchived.value);
    changeRequests.value = response.data ?? [];
  } catch (e) {
    error.value = `Failed to load change requests: ${errorMessage(e)}`;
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
  const result = await run(current.mode, current.changeRequest.id!, decisionRequest);
  if (result) {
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
  return [
    {key: 'open', title: 'Open', icon: 'mdi-open-in-app', onClick: () => openChangeRequest(cr)},
    {key: 'approve', title: 'Approve', icon: 'mdi-check', color: 'success', hidden: !actions.approve,
      onClick: () => { decision.value = {mode: 'approve', changeRequest: cr, raiseTo: actions.raiseTo}; }},
    {key: 'reject', title: 'Reject', icon: 'mdi-close', color: 'error', hidden: !actions.reject,
      onClick: () => { decision.value = {mode: 'reject', changeRequest: cr, raiseTo: []}; }},
    {key: 'review', title: 'Confirm review', icon: 'mdi-eye-check-outline', hidden: !actions.confirmReview,
      onClick: () => { decision.value = {mode: 'review', changeRequest: cr, raiseTo: []}; }},
    {key: 'submit', title: 'Submit', icon: 'mdi-send', hidden: !actions.submit, onClick: () => command(cr, 'submit')},
    {key: 'execute', title: 'Execute', icon: 'mdi-play', color: 'primary', hidden: !actions.execute,
      onClick: () => command(cr, 'execute')},
    {key: 'withdraw', title: 'Withdraw', icon: 'mdi-undo-variant', hidden: !actions.withdraw,
      onClick: () => command(cr, 'withdraw')},
    {key: 'archive', title: 'Archive', icon: 'mdi-archive-arrow-down-outline',
      hidden: !store.permissions?.admin || cr.archived || !isFinalState(cr.state), onClick: () => onArchive(cr)},
  ];
}

watch([stateFilter, awaitingMyDecision, includeArchived], () => loadChangeRequests());

onMounted(async () => {
  try {
    await store.load();
  } catch (e) {
    error.value = `Failed to load change management settings: ${errorMessage(e)}`;
  }
  // Approvers start with their queue; the watcher loads the list
  if (approver.value) {
    awaitingMyDecision.value = true;
  } else {
    await loadChangeRequests();
  }
});
</script>

<style scoped>
.cr-filters {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px 16px;
  margin-top: 12px;
  margin-bottom: 8px;
}

.cr-cards {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.cr-card {
  padding: 8px 4px 8px 12px;
}

.cr-card-body {
  min-width: 0;
}

.cr-card-title {
  overflow-wrap: anywhere;
}

.cr-filter-state {
  flex: 1 1 280px;
  min-width: 0;
  max-width: 560px;
}
</style>
