<template>
  <v-container
    id="admin-change-management"
    fluid
    tag="section"
  >
    <v-alert
      v-if="error"
      type="error"
      variant="tonal"
      class="mb-4"
    >
      {{ error }}
    </v-alert>

    <!-- Global settings -->
    <base-material-card>
      <template #heading>
        <overview-heading text="Change management" />
      </template>

      <v-card-text v-if="settingsForm">
        <v-switch
          v-model="settingsForm.enabledGlobally"
          label="Change control for all resources"
          hint="When on, changes of service instances need an approved change request; resources with an own setting (below) override this"
          persistent-hint
          color="primary"
          class="mb-2"
        />
        <v-switch
          v-model="settingsForm.executeOnApproval"
          label="Execute on approval"
          hint="Run a change as soon as it is approved; otherwise an operator executes it"
          persistent-hint
          color="primary"
          class="mb-4"
        />
        <v-select
          v-model="settingsForm.defaultRiskClass"
          :items="riskClassItems"
          label="Default risk class"
          hint="For change requests that do not name a class; also the lowest class anyone but an administrator can choose"
          persistent-hint
          variant="outlined"
          class="cm-default-class mb-4"
        />
        <v-text-field
          v-model.number="settingsForm.approvalValidityHours"
          type="number"
          min="0"
          label="Approval valid for (hours)"
          hint="An approved change that is not executed within this time expires; 0 = never"
          persistent-hint
          variant="outlined"
          class="cm-default-class mb-4"
        />
        <v-text-field
          v-model.number="settingsForm.agentRollbacksPerDay"
          type="number"
          min="0"
          label="Rollbacks of agents without approval (per instance and day)"
          hint="Only to the directly previous version; persons may roll back to any version that ran before"
          persistent-hint
          variant="outlined"
          class="cm-default-class"
        />
        <div class="d-flex justify-end mt-4">
          <v-btn
            color="primary"
            :loading="savingSettings"
            :disabled="!settingsChanged"
            @click="saveSettings"
          >
            Save
          </v-btn>
        </div>
      </v-card-text>
    </base-material-card>

    <!-- Risk classes -->
    <base-material-card>
      <template #heading>
        <overview-heading text="Risk classes" />
      </template>

      <v-data-table
        :headers="riskClassHeaders"
        :items="store.riskClasses"
        item-value="level"
        :mobile="smAndDown"
        no-data-text="No risk classes"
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
            class="text-body-small text-medium-emphasis"
          >
            {{ item.description }}
          </div>
        </template>
        <template #item.approvers="{ item }">
          <div class="d-flex flex-wrap ga-1 py-1">
            <v-chip
              v-for="role in item.approverRoles ?? []"
              :key="`r-${role}`"
              size="small"
              prepend-icon="mdi-account-key-outline"
            >
              {{ role }}
            </v-chip>
            <v-chip
              v-for="group in item.approverGroups ?? []"
              :key="`g-${group}`"
              size="small"
              prepend-icon="mdi-account-group-outline"
            >
              {{ group }}
            </v-chip>
          </div>
        </template>
        <template #item.agentsMayPropose="{ item }">
          <v-icon
            :icon="item.agentsMayPropose ? 'mdi-robot-outline' : 'mdi-robot-off-outline'"
            :color="item.agentsMayPropose ? 'success' : 'grey'"
            :title="item.agentsMayPropose ? 'Agents may propose' : 'Closed to agents'"
          />
        </template>
        <template #item.autoApprove="{ item }">
          <v-icon
            :icon="item.autoApprove ? 'mdi-check' : 'mdi-minus'"
            :color="item.autoApprove ? 'success' : 'grey'"
          />
        </template>
        <template #item.actions="{ item }">
          <RowActionsMenu
            :items="[
              { key: 'edit', title: 'Edit', icon: 'mdi-pencil', onClick: () => editRiskClass(item) },
              { key: 'delete', title: 'Delete', icon: 'mdi-delete', color: 'error', onClick: () => { riskClassToDelete = item; } },
            ]"
          />
        </template>
      </v-data-table>
      <div class="d-flex justify-end pa-2">
        <v-btn
          prepend-icon="mdi-plus"
          variant="tonal"
          @click="editRiskClass(null)"
        >
          Add risk class
        </v-btn>
      </div>
    </base-material-card>

    <!-- Resources with an own setting -->
    <base-material-card>
      <template #heading>
        <overview-heading text="Resources with own setting" />
      </template>

      <no-item-available-note
        v-if="resourceSettings.length === 0"
        item="resource with an own change control setting"
      />
      <v-data-table
        v-else
        :headers="resourceHeaders"
        :items="resourceSettings"
        item-value="resourceId"
        :mobile="smAndDown"
      >
        <template #item.resourceId="{ item }">
          <span v-if="resourceName(item.resourceId)">{{ resourceName(item.resourceId) }}</span>
          <span
            v-else
            class="text-mono"
          >{{ item.resourceId }}</span>
        </template>
        <template #item.enabled="{ item }">
          <v-chip
            size="small"
            :color="item.enabled ? 'success' : 'grey'"
            :prepend-icon="item.enabled ? 'mdi-shield-check' : 'mdi-shield-off-outline'"
          >
            {{ item.enabled ? 'Change control on' : 'Change control off' }}
          </v-chip>
        </template>
        <template #item.actions="{ item }">
          <RowActionsMenu
            :items="[
              { key: 'toggle', title: item.enabled ? 'Turn off' : 'Turn on', icon: 'mdi-toggle-switch-outline',
                onClick: () => setResource(item.resourceId!, !item.enabled) },
              { key: 'reset', title: 'Use global setting', icon: 'mdi-backup-restore',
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
      title="Delete risk class"
      :text="`Delete risk class ${riskClassToDelete?.level} '${riskClassToDelete?.name}'?`"
      confirm-button-label="Delete"
      cancel-button-label="Cancel"
      :confirm-loading="deleting"
      @canceled="riskClassToDelete = null"
      @confirmed="onDeleteRiskClass"
    />
  </v-container>
</template>

<script setup lang="ts">
import {computed, onMounted, ref} from "vue";
import {useDisplay} from "vuetify";
import {useToast} from "vue-toast-notification";
import logRequestError from "@/api/restApiHelper";
import ServiceManagementClient from "@/api/service-management/service-management-client";
import type {ChangeControlSettings, ResourceChangeControl, RiskClass} from "@/api/service-management/client";
import ConfirmDialog from "@/components/base/ConfirmDialog.vue";
import NoItemAvailableNote from "@/components/base/NoItemAvailableNote.vue";
import OverviewHeading from "@/components/base/OverviewHeading.vue";
import RowActionsMenu from "@/components/tables/RowActionsMenu.vue";
import RiskClassChip from "@/components/change_requests/RiskClassChip.vue";
import RiskClassDialog from "@/components/change_requests/RiskClassDialog.vue";
import {useChangeManagementStore} from "@/stores/changeManagementStore";
import {useResourceDevicesStore} from "@/stores/resourceDevicesStore";
import {riskClassLabel} from "@/utils/changeRequests";

const {smAndDown} = useDisplay();
const $toast = useToast();
const store = useChangeManagementStore();
const resourceDevicesStore = useResourceDevicesStore();

const error = ref<string | null>(null);
const settingsForm = ref<ChangeControlSettings | null>(null);
const savingSettings = ref(false);
const resourceSettings = ref<ResourceChangeControl[]>([]);
const showRiskClassDialog = ref(false);
const selectedRiskClass = ref<RiskClass | null>(null);
const riskClassToDelete = ref<RiskClass | null>(null);
const deleting = ref(false);

const riskClassHeaders = [
  {title: 'Level', key: 'level'},
  {title: 'Name', key: 'name'},
  {title: 'Approvals', key: 'requiredApprovals'},
  {title: 'Approvers', key: 'approvers', sortable: false},
  {title: 'Agents', key: 'agentsMayPropose'},
  {title: 'Auto-approve', key: 'autoApprove'},
  {title: '', key: 'actions', sortable: false, align: 'center' as const},
];

const resourceHeaders = [
  {title: 'Resource', key: 'resourceId'},
  {title: 'Setting', key: 'enabled'},
  {title: '', key: 'actions', sortable: false, align: 'center' as const},
];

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

function resourceName(id?: string): string | undefined {
  return id ? (resourceDevicesStore.resourceById(id)?.hostname ?? undefined) : undefined;
}

async function saveSettings() {
  if (!settingsForm.value) return;
  savingSettings.value = true;
  try {
    await store.saveSettings(settingsForm.value);
    settingsForm.value = {...store.settings};
    $toast.success('Settings saved');
  } catch (e) {
    logRequestError(e);
    $toast.error('Failed to save settings');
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
    $toast.success('Risk class deleted');
  } catch (e) {
    logRequestError(e);
    $toast.error('Failed to delete risk class');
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
    $toast.error('Failed to change the resource setting');
  }
}

async function resetResource(resourceId: string) {
  try {
    await ServiceManagementClient.changeRequestsApi.deleteResourceSetting(resourceId);
    await loadResourceSettings();
    $toast.success('Resource uses the global setting again');
  } catch (e) {
    logRequestError(e);
    $toast.error('Failed to reset the resource setting');
  }
}

onMounted(async () => {
  try {
    await Promise.all([store.load(true), loadResourceSettings()]);
    settingsForm.value = {...store.settings};
  } catch (e) {
    logRequestError(e);
    error.value = 'Failed to load the change management settings';
  }
});
</script>

<style scoped>
.cm-default-class {
  max-width: 400px;
}

.text-mono {
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  font-size: 0.85em;
}
</style>
