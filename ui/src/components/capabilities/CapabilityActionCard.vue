<script setup lang="ts">
import { watch } from 'vue';
import { useField } from 'vee-validate';
import type { ActionFormData, FormActionType } from './capabilityForm';

const props = defineProps<{ actionType: FormActionType; modelValue: ActionFormData }>();
const emit = defineEmits<{
  (e: 'update:modelValue', value: ActionFormData): void;
  (e: 'source-changed'): void;
}>();

const repoRule = (v: string) => {
  if (!v) return 'Repository is required';
  return /^(https?:\/\/|git@)/.test(v) || 'Must start with http://, https:// or git@';
};
const requiredRule = (label: string) => (v: string) => !!v || `${label} is required`;

const prefix = props.actionType;
const { value: repo, errorMessage: repoError } = useField<string>(`${prefix}.repo`, repoRule, {
  initialValue: props.modelValue.repo,
});
const { value: gitRef, errorMessage: branchError } = useField<string>(
  `${prefix}.ref`, requiredRule('Branch'), { initialValue: props.modelValue.ref });
const { value: playbook, errorMessage: playbookError } = useField<string>(
  `${prefix}.playbook`, requiredRule('Playbook'), { initialValue: props.modelValue.playbook });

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
        label="Repository"
        required
        class="mb-2"
        hide-details="auto"
        :error-messages="repoError"
        @blur="emit('source-changed')"
      />
      <v-text-field
        v-model="gitRef"
        label="Branch"
        required
        class="mb-2"
        hide-details="auto"
        :error-messages="branchError"
        @blur="emit('source-changed')"
      />
      <v-text-field
        v-model="playbook"
        label="Playbook"
        required
        hide-details="auto"
        :error-messages="playbookError"
      />
    </v-card-text>
  </v-card>
</template>
