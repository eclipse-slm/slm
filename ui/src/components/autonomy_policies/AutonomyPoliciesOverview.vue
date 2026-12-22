<template>
  <base-material-card>
    <template #heading>
      <overview-heading :text="t(`${prefix}.title`)" />
    </template>

    <div class="d-flex align-center mb-2">
      <div class="text-body-medium">
        {{ t(`${prefix}.intro`) }}
      </div>
      <v-spacer />
      <v-btn
        variant="text"
        icon="mdi-refresh"
        :aria-label="t(`${prefix}.refresh`)"
        @click="store.loadPolicies()"
      />
      <v-btn
        color="primary"
        prepend-icon="mdi-plus"
        @click="openEdit(null)"
      >
        {{ t(`${prefix}.create`) }}
      </v-btn>
    </div>

    <v-alert
      v-if="globalOff"
      type="error"
      variant="tonal"
      density="compact"
      class="mb-2"
      data-testid="autonomy-global-off"
    >
      <div class="d-flex align-center ga-2">
        <div>
          {{ t(`${prefix}.global.offText`) }}
          <span v-if="store.globalLevel?.changedBy">
            ({{ store.globalLevel.changedBy }}<span v-if="store.globalLevel.reason">: {{ store.globalLevel.reason }}</span>)
          </span>
        </div>
        <v-spacer />
        <v-btn
          v-if="isAdmin"
          variant="outlined"
          prepend-icon="mdi-power"
          @click="requestGlobalLevel('ENVELOPE')"
        >
          {{ t(`${prefix}.global.switchOn`) }}
        </v-btn>
        <v-btn
          variant="text"
          prepend-icon="mdi-history"
          data-testid="autonomy-global-history-button"
          @click="historyDialog = true"
        >
          {{ t(`${prefix}.global.history`) }}
        </v-btn>
      </div>
    </v-alert>
    <div
      v-else
      class="d-flex justify-end mb-2"
    >
      <v-btn
        variant="text"
        prepend-icon="mdi-history"
        class="mr-2"
        data-testid="autonomy-global-history-button"
        @click="historyDialog = true"
      >
        {{ t(`${prefix}.global.history`) }}
      </v-btn>
      <v-btn
        color="error"
        variant="outlined"
        prepend-icon="mdi-power"
        data-testid="autonomy-global-kill-switch"
        @click="requestGlobalLevel('PROPOSE_ONLY')"
      >
        {{ t(`${prefix}.global.switchOff`) }}
      </v-btn>
    </div>

    <v-data-table
      v-model:expanded="expanded"
      :headers="headers"
      :items="store.policies"
      :loading="store.apiState === ApiState.UPDATING"
      item-value="policyId"
      show-expand
      expand-on-click
    >
      <template #item.name="{ item }">
        <div class="font-weight-medium">
          {{ item.spec?.name }}
        </div>
        <div
          v-if="item.spec?.description"
          class="text-body-small"
        >
          {{ item.spec.description }}
        </div>
      </template>
      <template #item.status="{ item }">
        <v-chip
          :color="statusColor(item.status)"
          size="small"
          variant="tonal"
        >
          {{ t(`${prefix}.status.${item.status}`) }}
        </v-chip>
      </template>
      <template #item.level="{ item }">
        <autonomy-level-chip :level="store.levelOf(item.policyId)?.level" />
      </template>
      <template #item.contentHash="{ item }">
        <code :title="item.contentHash">{{ shortHash(item.contentHash) }}</code>
      </template>
      <template #item.approved="{ item }">
        {{ item.approvedBy ?? '' }}
        <div class="text-body-small">
          {{ formatAutonomyDate(item.approvedAt) }}
        </div>
      </template>
      <template #item.actions="{ item }">
        <div
          class="d-flex align-center ga-2 justify-end"
          @click.stop
        >
          <v-select
            v-if="isAdmin"
            :model-value="store.levelOf(item.policyId)?.level"
            :items="levelItems"
            :label="t(`${prefix}.levelSelect`)"
            density="compact"
            variant="outlined"
            hide-details
            class="autonomy-level-select"
            @update:model-value="requestLevel(item, $event)"
          />
          <v-btn
            color="error"
            variant="flat"
            prepend-icon="mdi-power"
            :disabled="(store.levelOf(item.policyId)?.level ?? 'PROPOSE_ONLY') === 'PROPOSE_ONLY'"
            @click="requestLevel(item, 'PROPOSE_ONLY')"
          >
            {{ t(`${prefix}.killSwitch`) }}
          </v-btn>
        </div>
      </template>
      <template #expanded-row="{ columns, item }">
        <tr>
          <td :colspan="columns.length">
            <autonomy-policy-details
              :policy="item"
              :is-admin="isAdmin"
              @edit="openEdit"
              @notify="notify"
            />
          </td>
        </tr>
      </template>
      <template #no-data>
        {{ t(`${prefix}.empty`) }}
      </template>
    </v-data-table>

    <autonomy-policy-edit-dialog
      v-model="editDialog"
      :policy="editedPolicy"
      @saved="notify(t(`${prefix}.edit.saved`))"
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

    <v-snackbar
      v-model="snackbar"
      color="success"
      :timeout="5000"
    >
      {{ snackbarText }}
    </v-snackbar>
  </base-material-card>
</template>

<script setup lang="ts">
import {computed, ref} from "vue";
import {useI18n} from "vue-i18n";
import ApiState from "@/api/apiState";
import type {AutonomyLevel, AutonomyPolicy} from "@/api/service-management/client";
import OverviewHeading from "@/components/base/OverviewHeading.vue";
import AutonomyGlobalHistoryDialog from "@/components/autonomy_policies/AutonomyGlobalHistoryDialog.vue";
import AutonomyLevelChip from "@/components/autonomy_policies/AutonomyLevelChip.vue";
import AutonomyPolicyDetails from "@/components/autonomy_policies/AutonomyPolicyDetails.vue";
import AutonomyPolicyEditDialog from "@/components/autonomy_policies/AutonomyPolicyEditDialog.vue";
import AutonomyReasonDialog from "@/components/autonomy_policies/AutonomyReasonDialog.vue";
import {formatAutonomyDate, shortHash, statusColor} from "@/components/autonomy_policies/autonomyPolicyFormat";
import {
    AUTONOMY_LEVELS,
    isRaise,
    requestErrorMessage,
    scopeSize,
    useAutonomyPoliciesStore,
} from "@/stores/autonomyPoliciesStore";
import {useUserStore} from "@/stores/userStore";

const {t} = useI18n();
const prefix = 'drawer.section.services.autonomyPolicies';
const store = useAutonomyPoliciesStore();
const userStore = useUserStore();

const isAdmin = computed(() => (userStore.userRoles ?? []).includes('slm-admin'));

const expanded = ref<string[]>([]);
const editDialog = ref(false);
const editedPolicy = ref<AutonomyPolicy | null>(null);
const snackbar = ref(false);
const snackbarText = ref('');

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
        {title: col('status'), key: 'status'},
        {title: col('version'), key: 'version'},
        {title: col('scope'), key: 'scope', value: (item: AutonomyPolicy) => scopeSize(item.spec)},
        {title: col('level'), key: 'level', value: (item: AutonomyPolicy) => store.levelOf(item.policyId)?.level ?? ''},
        {title: col('contentHash'), key: 'contentHash', sortable: false},
        {title: col('approved'), key: 'approved', value: (item: AutonomyPolicy) => item.approvedAt ?? ''},
        {title: '', key: 'actions', sortable: false, align: 'end' as const},
        {title: '', key: 'data-table-expand'},
    ];
});

const levelItems = computed(() => AUTONOMY_LEVELS.map(value => ({value, title: t(`${prefix}.level.${value}`)})));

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

function openEdit(policy: AutonomyPolicy | null) {
    editedPolicy.value = policy;
    editDialog.value = true;
}

function notify(text: string) {
    snackbarText.value = text;
    snackbar.value = true;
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
        notify(t(request.policy ? `${prefix}.levelChange.done` : `${prefix}.global.done`, {level: t(`${prefix}.level.${request.level}`)}));
    } catch (e) {
        levelError.value = requestErrorMessage(e);
    } finally {
        levelBusy.value = false;
    }
}
</script>

<style scoped>
.autonomy-level-select {
    min-width: 200px;
    max-width: 240px;
}
</style>
