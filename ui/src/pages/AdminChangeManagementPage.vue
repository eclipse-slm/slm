<template>
  <admin-section name="change-management">
    <v-alert
      v-if="error"
      type="error"
    >
      {{ error }}
    </v-alert>

    <base-material-card
      v-if="settingsForm"
      :title="$t('admin.changes.settings')"
    >
      <div class="change-settings">
        <v-switch
          v-model="settingsForm.enabledGlobally"
          :label="$t('admin.changes.enabled')"
          :hint="$t('admin.changes.enabledHint')"
          persistent-hint
          color="secondary"
        />
        <v-switch
          v-model="settingsForm.executeOnApproval"
          :label="$t('admin.changes.execute')"
          :hint="$t('admin.changes.executeHint')"
          persistent-hint
          color="secondary"
        />
        <v-select
          v-model="settingsForm.defaultRiskClass"
          :items="riskClassItems"
          :label="$t('admin.changes.defaultClass')"
          :hint="$t('admin.changes.defaultClassHint')"
          persistent-hint
        />
        <v-text-field
          v-model.number="settingsForm.approvalValidityHours"
          type="number"
          min="0"
          :label="$t('admin.changes.validity')"
          :hint="$t('admin.changes.validityHint')"
          persistent-hint
        />
        <v-text-field
          v-model.number="settingsForm.agentRollbacksPerDay"
          type="number"
          min="0"
          :label="$t('admin.changes.rollbacks')"
          :hint="$t('admin.changes.rollbacksHint')"
          persistent-hint
        />
      </div>
      <template #actions>
        <v-spacer />
        <v-btn
          color="primary"
          variant="flat"
          :loading="savingSettings"
          :disabled="!settingsChanged"
          @click="saveSettings"
        >
          {{ $t('admin.save') }}
        </v-btn>
      </template>
    </base-material-card>

    <base-material-card :title="$t('admin.changes.classes')">
      <template #after-heading>
        <v-btn
          prepend-icon="mdi-plus"
          @click="editRiskClass(null)"
        >
          {{ $t('admin.changes.addClass') }}
        </v-btn>
      </template>
      <v-data-table
        class="slm-stack"
        :headers="riskClassHeaders"
        :items="store.riskClasses"
        item-value="level"
        :cell-props="stackedCells"
        :no-data-text="$t('admin.changes.noClasses')"
        hide-default-footer
        :items-per-page="-1"
      >
        <template #item.name="{ item }">
          <risk-class-chip
            :level="item.level"
            :risk-classes="store.riskClasses"
          />
          <div
            v-if="item.description"
            class="text-muted"
          >
            {{ item.description }}
          </div>
        </template>
        <template #item.approvers="{ item }">
          {{ [...item.approverRoles ?? [], ...item.approverGroups ?? []].join(', ') || '–' }}
        </template>
        <template #item.agentsMayPropose="{ item }">
          {{ $t(item.agentsMayPropose ? 'admin.changes.mayPropose' : 'admin.changes.mayNotPropose') }}
        </template>
        <template #item.autoApprove="{ item }">
          {{ $t(item.autoApprove ? 'admin.changes.yes' : 'admin.changes.no') }}
        </template>
        <template #item.actions="{ item }">
          <RowActionsMenu
            :items="[
              { key: 'edit', title: $t('admin.edit'), icon: 'mdi-pencil', onClick: () => editRiskClass(item) },
              { key: 'delete', title: $t('admin.delete'), icon: 'mdi-delete', color: 'error', onClick: () => { riskClassToDelete = item; } },
            ]"
          />
        </template>
      </v-data-table>
    </base-material-card>

    <base-material-card :title="$t('admin.changes.devices')">
      <p
        v-if="resourceSettings.length === 0"
        class="text-muted ma-0"
      >
        {{ $t('admin.changes.noDevices') }}
      </p>
      <v-data-table
        v-else
        class="slm-stack"
        :headers="resourceHeaders"
        :items="resourceSettings"
        :items-per-page="25"
        :hide-default-footer="resourceSettings.length <= 25"
        :cell-props="stackedCells"
        item-value="resourceId"
      >
        <template #item.enabled="{ item }">
          <base-status-chip
            :tone="item.enabled ? 'success' : 'neutral'"
            :icon="item.enabled ? 'mdi-shield-check-outline' : 'mdi-shield-off-outline'"
            :text="$t(item.enabled ? 'admin.changes.on' : 'admin.changes.off')"
          />
        </template>
        <template #item.actions="{ item }">
          <RowActionsMenu
            :items="[
              { key: 'toggle', title: $t(item.enabled ? 'admin.changes.turnOff' : 'admin.changes.turnOn'), icon: 'mdi-toggle-switch-outline',
                onClick: () => setResource(item.resourceId!, !item.enabled) },
              { key: 'reset', title: $t('admin.changes.useGeneral'), icon: 'mdi-backup-restore',
                onClick: () => resetResource(item.resourceId!) },
            ]"
          />
        </template>
      </v-data-table>
    </base-material-card>

    <RiskClassDialog
      :show="showRiskClassDialog"
      :risk-class="selectedRiskClass"
      :existing-levels="store.riskClasses.map(rc => rc.level ?? 0)"
      @canceled="showRiskClassDialog = false"
      @confirmed="showRiskClassDialog = false"
    />

    <ConfirmDialog
      :show="riskClassToDelete !== null"
      attention
      :title="$t('admin.changes.deleteClassTitle')"
      :text="$t('admin.changes.deleteClassText', {level: riskClassToDelete?.level, name: riskClassToDelete?.name})"
      :confirm-button-label="$t('admin.delete')"
      :cancel-button-label="$t('admin.cancel')"
      :confirm-loading="deleting"
      @canceled="riskClassToDelete = null"
      @confirmed="onDeleteRiskClass"
    />
  </admin-section>
</template>

<script setup lang="ts">
import {computed, onMounted, ref} from "vue";
import {useI18n} from "vue-i18n";
import {useToast} from "@/utils/toast";
import logRequestError from "@/api/restApiHelper";
import ServiceManagementClient from "@/api/service-management/service-management-client";
import type {ChangeControlSettings, ResourceChangeControl, RiskClass} from "@/api/service-management/client";
import ConfirmDialog from "@/components/base/ConfirmDialog.vue";
import AdminSection from "@/components/admin/AdminSection.vue";
import RowActionsMenu from "@/components/tables/RowActionsMenu.vue";
import RiskClassChip from "@/components/change_requests/RiskClassChip.vue";
import RiskClassDialog from "@/components/change_requests/RiskClassDialog.vue";
import {useChangeManagementStore} from "@/stores/changeManagementStore";
import {useDeviceNamesStore} from "@/stores/deviceNamesStore";
import {apiErrorMessage} from "@/utils/apiError";
import {riskClassLabel} from "@/utils/changeRequests";
import {stackedCells} from "@/utils/stackedCells";

const {t} = useI18n();
const $toast = useToast();
const store = useChangeManagementStore();
const deviceNamesStore = useDeviceNamesStore();

const error = ref<string | null>(null);
const settingsForm = ref<ChangeControlSettings | null>(null);
const savingSettings = ref(false);
const resourceSettings = ref<ResourceChangeControl[]>([]);
const showRiskClassDialog = ref(false);
const selectedRiskClass = ref<RiskClass | null>(null);
const riskClassToDelete = ref<RiskClass | null>(null);
const deleting = ref(false);

const riskClassHeaders = computed(() => [
  {title: t('admin.changes.level'), key: 'level'},
  {title: t('admin.name'), key: 'name'},
  {title: t('admin.changes.approvals'), key: 'requiredApprovals'},
  {title: t('admin.changes.approvers'), key: 'approvers', sortable: false},
  {title: t('admin.changes.agents'), key: 'agentsMayPropose'},
  {title: t('admin.changes.auto'), key: 'autoApprove'},
  {title: '', key: 'actions', sortable: false, align: 'end' as const},
]);

const resourceHeaders = computed(() => [
  {title: t('admin.changes.device'), key: 'resourceId', value: (item: ResourceChangeControl) => resourceName(item.resourceId)},
  {title: t('admin.changes.setting'), key: 'enabled'},
  {title: '', key: 'actions', sortable: false, align: 'end' as const},
]);

const riskClassItems = computed(() => store.riskClasses.map(rc => ({
  title: riskClassLabel(rc.level, store.riskClasses),
  value: rc.level,
})));

const settingsChanged = computed(() => !!settingsForm.value && !!store.settings && (
  settingsForm.value.enabledGlobally !== store.settings.enabledGlobally
  || settingsForm.value.executeOnApproval !== store.settings.executeOnApproval
  || settingsForm.value.defaultRiskClass !== store.settings.defaultRiskClass
  || settingsForm.value.approvalValidityHours !== store.settings.approvalValidityHours
  || settingsForm.value.agentRollbacksPerDay !== store.settings.agentRollbacksPerDay));

function resourceName(id?: string): string {
  return deviceNamesStore.nameOf(id) ?? id ?? '';
}

async function saveSettings() {
  if (!settingsForm.value) return;
  savingSettings.value = true;
  try {
    await store.saveSettings(settingsForm.value);
    settingsForm.value = {...store.settings};
    $toast.success(t('admin.changes.saved'));
  } catch (e) {
    logRequestError(e);
    $toast.error(apiErrorMessage(e, t('admin.changes.saveFailed')));
  } finally {
    savingSettings.value = false;
  }
}

function editRiskClass(riskClass: RiskClass | null) {
  selectedRiskClass.value = riskClass;
  showRiskClassDialog.value = true;
}

async function onDeleteRiskClass() {
  const riskClass = riskClassToDelete.value;
  if (!riskClass) return;
  deleting.value = true;
  try {
    await store.deleteRiskClass(riskClass.level!);
    $toast.success(t('admin.changes.classDeleted'));
  } catch (e) {
    logRequestError(e);
    $toast.error(apiErrorMessage(e, t('admin.changes.classDeleteFailed')));
  } finally {
    deleting.value = false;
    riskClassToDelete.value = null;
  }
}

async function loadResourceSettings() {
  resourceSettings.value = (await ServiceManagementClient.changeRequestsApi.getResourceSettings()).data ?? [];
}

async function setResource(resourceId: string, enabled: boolean) {
  try {
    await ServiceManagementClient.changeRequestsApi.putResourceSetting(resourceId, {enabled});
    await loadResourceSettings();
  } catch (e) {
    logRequestError(e);
    $toast.error(apiErrorMessage(e, t('admin.changes.deviceFailed')));
  }
}

async function resetResource(resourceId: string) {
  try {
    await ServiceManagementClient.changeRequestsApi.deleteResourceSetting(resourceId);
    await loadResourceSettings();
    $toast.success(t('admin.changes.deviceReset'));
  } catch (e) {
    logRequestError(e);
    $toast.error(apiErrorMessage(e, t('admin.changes.deviceFailed')));
  }
}

onMounted(async () => {
  try {
    await Promise.all([store.load(true), loadResourceSettings()]);
    settingsForm.value = {...store.settings};
  } catch (e) {
    logRequestError(e);
    error.value = apiErrorMessage(e, t('admin.changes.loadFailed'));
  }
});
</script>

<style scoped>
.change-settings {
  display: grid;
  gap: 16px 24px;
  grid-template-columns: repeat(auto-fit, minmax(min(320px, 100%), 1fr));
}
</style>
