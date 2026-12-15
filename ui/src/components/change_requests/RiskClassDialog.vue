<template>
  <ConfirmDialog
    :show="show"
    :title="isEdit ? `Edit risk class ${form.level}` : 'Add risk class'"
    confirm-button-label="Save"
    cancel-button-label="Cancel"
    :confirm-button-disabled="!valid"
    :confirm-loading="loading"
    width="640"
    @canceled="emit('canceled')"
    @confirmed="onSave"
  >
    <template #content>
      <div class="rc-form">
        <v-text-field
          v-model.number="form.level"
          label="Level"
          type="number"
          min="0"
          :disabled="isEdit"
          :error-messages="levelError"
          hint="Higher level = higher risk"
          persistent-hint
          variant="outlined"
        />
        <v-text-field
          v-model="form.name"
          label="Name"
          variant="outlined"
          :error-messages="form.name.trim() ? [] : ['Required']"
        />
        <v-textarea
          v-model="form.description"
          label="Description"
          rows="2"
          auto-grow
          variant="outlined"
        />
        <v-text-field
          v-model.number="form.requiredApprovals"
          label="Required approvals"
          type="number"
          min="0"
          variant="outlined"
          :error-messages="form.requiredApprovals >= 0 ? [] : ['Must not be negative']"
          hint="Distinct persons who must approve; the requester never counts"
          persistent-hint
        />
        <v-combobox
          v-model="form.approverRoles"
          label="Approver roles"
          multiple
          chips
          closable-chips
          clearable
          variant="outlined"
          hint="Realm roles allowed to approve, e.g. slm-admin; press Enter after each"
          persistent-hint
        />
        <v-combobox
          v-model="form.approverGroups"
          label="Approver groups"
          multiple
          chips
          closable-chips
          clearable
          variant="outlined"
          hint="Group paths allowed to approve, e.g. /ops; press Enter after each"
          persistent-hint
        />
        <v-switch
          v-model="form.agentsMayPropose"
          label="Agents may propose changes of this class"
          color="primary"
          hide-details
        />
        <v-switch
          v-model="form.autoApprove"
          label="Approve automatically (with review afterwards)"
          color="primary"
          hide-details
        />
      </div>
    </template>
  </ConfirmDialog>
</template>

<script setup lang="ts">
import {computed, ref, watch} from "vue";
import {useToast} from "vue-toast-notification";
import logRequestError from "@/api/restApiHelper";
import type {RiskClass} from "@/api/service-management/client";
import ConfirmDialog from "@/components/base/ConfirmDialog.vue";
import {useChangeManagementStore} from "@/stores/changeManagementStore";

const props = withDefaults(defineProps<{
  show: boolean,
  riskClass?: RiskClass | null,
  existingLevels?: number[],
}>(), {riskClass: null, existingLevels: () => []});

const emit = defineEmits<{ (e: 'canceled'): void, (e: 'confirmed'): void }>();

const $toast = useToast();
const store = useChangeManagementStore();

interface RiskClassForm {
  level: number,
  name: string,
  description: string,
  requiredApprovals: number,
  approverRoles: string[],
  approverGroups: string[],
  agentsMayPropose: boolean,
  autoApprove: boolean,
}

function toForm(rc: RiskClass | null): RiskClassForm {
  return {
    level: rc?.level ?? (props.existingLevels.length ? Math.max(...props.existingLevels) + 1 : 0),
    name: rc?.name ?? '',
    description: rc?.description ?? '',
    requiredApprovals: rc?.requiredApprovals ?? 1,
    approverRoles: [...(rc?.approverRoles ?? [])],
    approverGroups: [...(rc?.approverGroups ?? [])],
    agentsMayPropose: rc?.agentsMayPropose ?? false,
    autoApprove: rc?.autoApprove ?? false,
  };
}

const form = ref<RiskClassForm>(toForm(null));
const loading = ref(false);
const isEdit = computed(() => props.riskClass !== null);

watch(() => props.show, (show) => {
  if (show) form.value = toForm(props.riskClass);
}, {immediate: true});

const levelError = computed(() => {
  const level = form.value.level;
  if (!Number.isInteger(level) || level < 0) return ['A whole number ≥ 0'];
  if (!isEdit.value && props.existingLevels.includes(level)) return ['This level exists already'];
  return [];
});

const valid = computed(() => levelError.value.length === 0 && form.value.name.trim() !== ''
  && Number.isInteger(form.value.requiredApprovals) && form.value.requiredApprovals >= 0);

async function onSave() {
  loading.value = true;
  try {
    const f = form.value;
    await store.saveRiskClass({
      level: f.level,
      name: f.name.trim(),
      description: f.description.trim() || undefined,
      requiredApprovals: f.requiredApprovals,
      approverRoles: new Set(f.approverRoles.map(r => r.trim()).filter(Boolean)),
      approverGroups: new Set(f.approverGroups.map(g => g.trim()).filter(Boolean)),
      agentsMayPropose: f.agentsMayPropose,
      autoApprove: f.autoApprove,
    });
    $toast.success('Risk class saved');
    emit('confirmed');
  } catch (e) {
    logRequestError(e);
    $toast.error('Failed to save risk class');
  } finally {
    loading.value = false;
  }
}
</script>

<style scoped>
.rc-form {
  display: flex;
  flex-direction: column;
  gap: 12px;
}
</style>
