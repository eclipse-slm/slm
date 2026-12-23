<template>
  <base-page-header
    id="autonomy-policies"
    :title="t(`${prefix}.title`)"
    :text="t('policies.text')"
  >
    <v-btn
      prepend-icon="mdi-history"
      data-testid="autonomy-global-history-button"
      @click="historyDialog = true"
    >
      {{ t(`${prefix}.global.history`) }}
    </v-btn>
    <v-btn
      color="primary"
      prepend-icon="mdi-plus"
      @click="openEdit(null)"
    >
      {{ t(`${prefix}.create`) }}
    </v-btn>
  </base-page-header>

  <v-card
    class="policy-global"
    :class="{'policy-global--off': globalOff}"
  >
    <div :data-testid="globalOff ? 'autonomy-global-off' : undefined">
      <strong>{{ t(globalOff ? 'policies.globalOff' : 'policies.globalOn') }}</strong>
      <p class="text-muted">
        {{ globalOff ? t(`${prefix}.global.offText`) : t('policies.globalText') }}
        <span v-if="globalOff && store.globalLevel?.changedBy">
          ({{ store.globalLevel.changedBy }}{{ store.globalLevel.reason ? `: ${store.globalLevel.reason}` : '' }})
        </span>
      </p>
    </div>
    <v-btn
      v-if="!globalOff"
      class="text-error"
      prepend-icon="mdi-power"
      data-testid="autonomy-global-kill-switch"
      @click="requestGlobalLevel('PROPOSE_ONLY')"
    >
      {{ t(`${prefix}.global.switchOff`) }}
    </v-btn>
    <v-btn
      v-else-if="isAdmin"
      prepend-icon="mdi-power"
      @click="requestGlobalLevel('ENVELOPE')"
    >
      {{ t(`${prefix}.global.switchOn`) }}
    </v-btn>
  </v-card>

  <base-empty-state
    v-if="store.policies.length === 0"
    icon="mdi-shield-check-outline"
    :title="t(`${prefix}.empty`)"
    :text="t('policies.emptyText')"
  />
  <v-card v-else>
    <v-data-table
      v-model:expanded="expanded"
      class="slm-stack policy-table"
      :headers="headers"
      :items="store.policies"
      :items-per-page="25"
      :hide-default-footer="store.policies.length <= 25"
      :loading="store.apiState === ApiState.UPDATING"
      :cell-props="stackedCells"
      item-value="policyId"
      show-expand
      expand-on-click
    >
      <template #item.name="{ item }">
        <strong>{{ item.spec?.name }}</strong>
        <div class="text-muted">
          {{ item.spec?.description }}
        </div>
      </template>
      <template #item.scope="{ item }">
        {{ scopeText(item) }}
      </template>
      <template #item.risk="{ item }">
        <RiskClassChip
          :level="item.spec?.envelope?.maxRiskClass"
          :risk-classes="changeManagementStore.riskClasses"
        />
      </template>
      <template #item.status="{ item }">
        <base-status-chip
          :tone="policyStatusTone(item.status)"
          :text="t(`${prefix}.status.${item.status}`)"
          :title="[item.approvedBy, formatDateTime(item.approvedAt)].filter(Boolean).join(' · ')"
        />
        <span class="text-muted ml-1">{{ t('policies.version', {n: item.version}) }}</span>
      </template>
      <template #item.level="{ item }">
        <v-switch
          class="d-inline-flex"
          :model-value="levelOf(item) === 'ENVELOPE'"
          :label="levelOf(item) ? t(levelOf(item) === 'ENVELOPE' ? 'policies.on' : 'policies.off') : t(`${prefix}.level.unknown`)"
          :aria-label="t('policies.switchLabel', {name: item.spec?.name})"
          :disabled="!isAdmin && levelOf(item) !== 'ENVELOPE'"
          color="secondary"
          density="compact"
          hide-details
          @click.stop
          @update:model-value="requestLevel(item, $event ? 'ENVELOPE' : 'PROPOSE_ONLY')"
        />
      </template>
      <template #expanded-row="{ columns, item }">
        <tr class="policy-table__details">
          <td :colspan="columns.length">
            <autonomy-policy-details
              :policy="item"
              :is-admin="isAdmin"
              @edit="openEdit"
            />
          </td>
        </tr>
      </template>
    </v-data-table>
  </v-card>

  <autonomy-policy-edit-dialog
    v-model="editDialog"
    :policy="editedPolicy"
    @saved="$toast.success(t(`${prefix}.edit.saved`))"
  />

  <autonomy-global-history-dialog v-model="historyDialog" />

  <autonomy-reason-dialog
    v-model="levelDialog"
    :title="levelDialogTitle"
    :text="levelDialogText"
    :confirm-text="levelRequest?.level === 'PROPOSE_ONLY' ? t(`${prefix}.killSwitch`) : t(`${prefix}.levelChange.confirm`)"
    :confirm-color="levelRequest?.level === 'PROPOSE_ONLY' ? 'error' : 'primary'"
    :busy="levelBusy"
    :error-message="levelError"
    @confirm="applyLevel"
  />
</template>

<script setup lang="ts">
import {computed, onMounted, ref} from "vue";
import {useI18n} from "vue-i18n";
import ApiState from "@/api/apiState";
import logRequestError from "@/api/restApiHelper";
import type {AutonomyLevel, AutonomyPolicy} from "@/api/service-management/client";
import AutonomyGlobalHistoryDialog from "@/components/autonomy_policies/AutonomyGlobalHistoryDialog.vue";
import AutonomyPolicyDetails from "@/components/autonomy_policies/AutonomyPolicyDetails.vue";
import AutonomyPolicyEditDialog from "@/components/autonomy_policies/AutonomyPolicyEditDialog.vue";
import AutonomyReasonDialog from "@/components/autonomy_policies/AutonomyReasonDialog.vue";
import RiskClassChip from "@/components/change_requests/RiskClassChip.vue";
import {usePolicyNames} from "@/components/autonomy_policies/usePolicyNames";
import {policyStatusTone} from "@/components/autonomy_policies/autonomyPolicyFormat";
import {
    isRaise,
    requestErrorMessage,
    scopeSize,
    useAutonomyPoliciesStore,
} from "@/stores/autonomyPoliciesStore";
import {useChangeManagementStore} from "@/stores/changeManagementStore";
import {useUserStore} from "@/stores/userStore";
import {formatDateTime} from "@/utils/dateUtils";
import {stackedCells} from "@/utils/stackedCells";
import {useToast} from "@/utils/toast";

const {t} = useI18n();
const prefix = 'drawer.section.services.autonomyPolicies';
const $toast = useToast();
const store = useAutonomyPoliciesStore();
const changeManagementStore = useChangeManagementStore();
const {load, scopeNames} = usePolicyNames();
const userStore = useUserStore();

const isAdmin = computed(() => (userStore.userRoles ?? []).includes('slm-admin'));

const expanded = ref<string[]>([]);
const editDialog = ref(false);
const editedPolicy = ref<AutonomyPolicy | null>(null);

const historyDialog = ref(false);
const levelDialog = ref(false);
/** policy null: the global level */
const levelRequest = ref<{ policy: AutonomyPolicy | null, level: AutonomyLevel } | null>(null);

const globalOff = computed(() => store.globalLevel?.level === 'PROPOSE_ONLY');
const levelBusy = ref(false);
const levelError = ref('');

const headers = computed(() => {
    const col = (key: string) => t(`${prefix}.column.${key}`);
    return [
        {title: col('name'), key: 'name', value: (item: AutonomyPolicy) => item.spec?.name ?? ''},
        {title: t('policies.appliesTo'), key: 'scope', value: (item: AutonomyPolicy) => scopeSize(item.spec)},
        {title: t('policies.highestRisk'), key: 'risk', value: (item: AutonomyPolicy) => item.spec?.envelope?.maxRiskClass ?? 0},
        {title: col('status'), key: 'status'},
        {title: t('policies.autonomy'), key: 'level', value: (item: AutonomyPolicy) => store.levelOf(item.policyId)?.level ?? ''},
        {title: '', key: 'data-table-expand', align: 'end' as const},
    ];
});

const levelDialogTitle = computed(() => {
    const request = levelRequest.value;
    if (!request) return '';
    if (!request.policy) {
        return request.level === 'PROPOSE_ONLY' ? t(`${prefix}.global.offTitle`) : t(`${prefix}.global.onTitle`);
    }
    const name = request.policy.spec?.name ?? '';
    return request.level === 'PROPOSE_ONLY'
        ? t(`${prefix}.levelChange.killSwitchTitle`, {name})
        : t(`${prefix}.levelChange.title`, {name, level: t(`${prefix}.level.${request.level}`)});
});

const levelDialogText = computed(() => {
    const request = levelRequest.value;
    if (!request) return '';
    if (!request.policy) {
        return request.level === 'PROPOSE_ONLY' ? t(`${prefix}.global.offDialogText`) : t(`${prefix}.global.onDialogText`);
    }
    if (request.level === 'PROPOSE_ONLY') return t(`${prefix}.levelChange.killSwitchText`);
    return isRaise(store.levelOf(request.policy.policyId)?.level, request.level)
        ? t(`${prefix}.levelChange.raiseText`)
        : t(`${prefix}.levelChange.lowerText`);
});

/** "ipc-1, ipc-2 +3" */
function scopeText(policy: AutonomyPolicy) {
    const names = Object.values(scopeNames(policy.spec)).flat();
    return names.slice(0, 2).join(', ') + (names.length > 2 ? ` +${names.length - 2}` : '');
}

/** Everybody may switch autonomy off, only admins switch it on. */
const levelOf = (policy: AutonomyPolicy) => store.levelOf(policy.policyId)?.level;

onMounted(() => {
    load();
    changeManagementStore.load().catch(logRequestError);
});

function openEdit(policy: AutonomyPolicy | null) {
    editedPolicy.value = policy;
    editDialog.value = true;
}

function requestLevel(policy: AutonomyPolicy, level: AutonomyLevel | null) {
    if (!level || !policy.policyId || store.levelOf(policy.policyId)?.level === level) return;
    levelRequest.value = {policy, level};
    levelError.value = '';
    levelDialog.value = true;
}

function requestGlobalLevel(level: AutonomyLevel) {
    levelRequest.value = {policy: null, level};
    levelError.value = '';
    levelDialog.value = true;
}

async function applyLevel(reason: string) {
    const request = levelRequest.value;
    if (!request || (request.policy && !request.policy.policyId)) return;
    levelBusy.value = true;
    levelError.value = '';
    try {
        if (request.policy) {
            await store.setLevel(request.policy.policyId!, request.level, reason || undefined);
        } else {
            await store.setGlobalLevel(request.level, reason || undefined);
        }
        levelDialog.value = false;
        $toast.success(t(request.policy ? `${prefix}.levelChange.done` : `${prefix}.global.done`, {level: t(`${prefix}.level.${request.level}`)}));
    } catch (e) {
        levelError.value = requestErrorMessage(e);
    } finally {
        levelBusy.value = false;
    }
}
</script>

<style scoped lang="scss">
.policy-global {
  display: flex;
  flex-wrap: wrap;
  gap: 12px 20px;
  align-items: center;
  padding: 16px 18px;

  > div { flex: 1 1 260px; }
  p { margin: 2px 0 0; }

  &--off { background: rgb(var(--v-theme-error-soft)); }
}

.policy-table__details > td {
  padding-block: 12px 20px !important;
  background: none !important;
}

.policy-table .v-switch { vertical-align: middle; }
</style>
