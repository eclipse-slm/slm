<script setup lang="ts">
import { nextTick, watch } from 'vue';
import { useField, useForm } from 'vee-validate';
import type { Profiler } from '@/api/resource-management/client';
import { useProfilersStore } from '@/stores/profilersStore';
import { isNameTaken } from './profilerForm';
import type { ProfilerForm, ProfilerFormData } from './profilerForm';

const props = defineProps<{ modelValue: ProfilerForm; edit: boolean; profiler?: Profiler | null }>();
const emit = defineEmits<{ (e: 'update:modelValue', value: ProfilerForm): void }>();

const profilersStore = useProfilersStore();

const parameterNames = (props.profiler?.action?.parameter ?? []).map((p) => p.variable);

const { validate } = useForm();

function required(label: string) {
  return (v: string) => !!v && v.trim() !== '' || `${label} is required`;
}

const { value: name, errorMessage: nameError } = useField<string>('name', (v: string) => {
  if (!v || !v.trim()) return 'Name is required';
  return !isNameTaken(v, profilersStore.profilers, props.profiler?.id) || 'A profiler with this name already exists';
}, { initialValue: props.modelValue.formData.name, validateOnMount: props.edit });
const { value: repo, errorMessage: repoError } = useField<string>('repo', required('Repository'),
  { initialValue: props.modelValue.formData.repo });
const { value: gitRef, errorMessage: branchError } = useField<string>('ref', required('Branch'),
  { initialValue: props.modelValue.formData.ref });
const { value: playbook, errorMessage: playbookError } = useField<string>('playbook', required('Playbook'),
  { initialValue: props.modelValue.formData.playbook });

function currentFormData(): ProfilerFormData {
  return {
    name: name.value ?? '',
    repo: repo.value ?? '',
    ref: gitRef.value ?? '',
    playbook: playbook.value ?? '',
  };
}

// Sync incoming modelValue (e.g. dialog reset) to fields
watch(() => props.modelValue, (val) => {
  if (JSON.stringify(val.formData) === JSON.stringify(currentFormData())) return;
  const f = val.formData;
  name.value = f.name;
  repo.value = f.repo;
  gitRef.value = f.ref;
  playbook.value = f.playbook;
});

// Emit changes to parent
let validationRun = 0;
watch([name, repo, gitRef, playbook], async () => {
  const run = ++validationRun;
  await nextTick();
  const result = await validate({ mode: 'silent' }); // silent: do not flag untouched fields as errors
  if (run !== validationRun) return; // a newer change superseded this run
  emit('update:modelValue', { isFormValid: result.valid, formData: currentFormData() });
}, { immediate: true });
</script>

<template>
  <form @submit.prevent>
    <v-text-field
      v-model="name"
      label="Name"
      required
      :error-messages="nameError"
    />
    <v-text-field
      v-model="repo"
      label="Repository"
      required
      :error-messages="repoError"
    />
    <v-text-field
      v-model="gitRef"
      label="Branch"
      required
      :error-messages="branchError"
    />
    <v-text-field
      v-model="playbook"
      label="Playbook"
      required
      :error-messages="playbookError"
    />

    <div
      v-if="parameterNames.length"
      class="mt-2"
    >
      <div class="text-label-large mb-1">
        Parameters
      </div>
      <v-chip
        v-for="variable in parameterNames"
        :key="variable"
        class="mr-1"
        size="small"
      >
        {{ variable }}
      </v-chip>
    </div>
  </form>
</template>
