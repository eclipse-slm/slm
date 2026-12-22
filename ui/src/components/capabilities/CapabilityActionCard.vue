<script setup lang="ts">
import { watch } from 'vue';
import { useI18n } from 'vue-i18n';
import { useField } from 'vee-validate';
import type { ActionFormData, FormActionType } from './capabilityForm';

const props = defineProps<{ actionType: FormActionType; modelValue: ActionFormData }>();
const emit = defineEmits<{
  (e: 'update:modelValue', value: ActionFormData): void;
  (e: 'source-changed'): void;
}>();

const { t } = useI18n();

const repoRule = (v: string) => {
  if (!v) return t('admin.capabilities.form.required', { field: t('admin.capabilities.repository') });
  return /^(https?:\/\/|git@)/.test(v) || t('admin.capabilities.form.repoRule');
};
const requiredRule = (label: string) => (v: string) => !!v || t('admin.capabilities.form.required', { field: t(`admin.capabilities.${label}`) });

const prefix = props.actionType;
const { value: repo, errorMessage: repoError } = useField<string>(`${prefix}.repo`, repoRule, {
  initialValue: props.modelValue.repo,
});
const { value: gitRef, errorMessage: branchError } = useField<string>(
  `${prefix}.ref`, requiredRule('branch'), { initialValue: props.modelValue.ref });
const { value: playbook, errorMessage: playbookError } = useField<string>(
  `${prefix}.playbook`, requiredRule('playbook'), { initialValue: props.modelValue.playbook });

watch(() => props.modelValue, (val) => {
  repo.value = val.repo;
  gitRef.value = val.ref;
  playbook.value = val.playbook;
});

watch([repo, gitRef, playbook], () => {
  const m = props.modelValue;
  if (m.repo === repo.value && m.ref === gitRef.value && m.playbook === playbook.value) {
    return;
  }
  emit('update:modelValue', {
    ...m, // keep imported fields the card does not edit (image, connection types, ...)
    repo: repo.value ?? '',
    ref: gitRef.value ?? '',
    playbook: playbook.value ?? '',
  });
});
</script>

<template>
  <v-card
    variant="outlined"
    class="mt-4 mb-4"
  >
    <v-card-text>
      <v-text-field
        v-model="repo"
        :label="$t('admin.capabilities.repository')"
        required
        class="mb-2"
        hide-details="auto"
        :error-messages="repoError"
        @blur="emit('source-changed')"
      />
      <v-text-field
        v-model="gitRef"
        :label="$t('admin.capabilities.branch')"
        required
        class="mb-2"
        hide-details="auto"
        :error-messages="branchError"
        @blur="emit('source-changed')"
      />
      <v-text-field
        v-model="playbook"
        :label="$t('admin.capabilities.playbook')"
        required
        hide-details="auto"
        :error-messages="playbookError"
      />
    </v-card-text>
  </v-card>
</template>
