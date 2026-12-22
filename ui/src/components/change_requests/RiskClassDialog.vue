<template>
  <ConfirmDialog
    :show="show"
    :title="isEdit ? t('changes.riskClass.edit', {level: form.level}) : t('changes.riskClass.add')"
    :confirm-button-label="t('changes.riskClass.save')"
    :cancel-button-label="t('changes.cancel')"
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
          :label="t('changes.riskClass.level')"
          type="number"
          min="0"
          :disabled="isEdit"
          :error-messages="levelError"
          :hint="t('changes.riskClass.levelHint')"
          persistent-hint
        />
        <v-text-field
          v-model="form.name"
          :label="t('changes.riskClass.name')"
          :error-messages="form.name.trim() ? [] : [t('changes.riskClass.required')]"
        />
        <v-textarea
          v-model="form.description"
          :label="t('changes.riskClass.description')"
          rows="2"
          auto-grow
        />
        <v-text-field
          v-model.number="form.requiredApprovals"
          :label="t('changes.riskClass.approvals')"
          type="number"
          min="0"
          :error-messages="form.requiredApprovals >= 0 ? [] : [t('changes.riskClass.negative')]"
          :hint="t('changes.riskClass.approvalsHint')"
          persistent-hint
        />
        <v-combobox
          v-model="form.approverRoles"
          :label="t('changes.riskClass.roles')"
          multiple
          chips
          closable-chips
          clearable
          :hint="t('changes.riskClass.rolesHint')"
          persistent-hint
        />
        <v-combobox
          v-model="form.approverGroups"
          :label="t('changes.riskClass.groups')"
          multiple
          chips
          closable-chips
          clearable
          :hint="t('changes.riskClass.groupsHint')"
          persistent-hint
        />
        <v-switch
          v-model="form.agentsMayPropose"
          :label="t('changes.riskClass.agents')"
          color="primary"
          hide-details
        />
        <v-switch
          v-model="form.autoApprove"
          :label="t('changes.riskClass.auto')"
          color="primary"
          hide-details
        />
      </div>
    </template>
  </ConfirmDialog>
</template>

<script setup lang="ts">
import {computed, ref, watch} from "vue";
import {useI18n} from "vue-i18n";
import {useToast} from "@/utils/toast";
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

const {t} = useI18n();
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
  if (!Number.isInteger(level) || level < 0) return [t('changes.riskClass.levelInvalid')];
  if (!isEdit.value && props.existingLevels.includes(level)) return [t('changes.riskClass.levelExists')];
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
    $toast.success(t('changes.riskClass.saved'));
    emit('confirmed');
  } catch (e) {
    logRequestError(e);
    $toast.error(t('changes.riskClass.failed'));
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
