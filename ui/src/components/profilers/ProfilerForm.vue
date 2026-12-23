<script setup lang="ts">
import { nextTick, watch } from 'vue';
import { useI18n } from 'vue-i18n';
import { useField, useForm } from 'vee-validate';
import type { Profiler } from '@/api/resource-management/client';
import { useProfilersStore } from '@/stores/profilersStore';
import { isNameTaken } from './profilerForm';
import type { ProfilerForm, ProfilerFormData } from './profilerForm';

const props = defineProps<{ modelValue: ProfilerForm; edit: boolean; profiler?: Profiler | null }>();
const emit = defineEmits<{ (e: 'update:modelValue', value: ProfilerForm): void }>();

const { t } = useI18n();
const profilersStore = useProfilersStore();

const parameterNames = (props.profiler?.action?.parameter ?? []).map((p) => p.variable);

const { validate } = useForm();

function required(label: string) {
  return (v: string) => !!v && v.trim() !== '' || t('admin.profilers.required', { field: t(`admin.profilers.${label}`) });
}

const { value: name, errorMessage: nameError } = useField<string>('name', (v: string) => {
  if (!v || !v.trim()) return t('admin.profilers.required', { field: t('admin.name') });
  return !isNameTaken(v, profilersStore.profilers, props.profiler?.id) || t('admin.profilers.nameTaken');
}, { initialValue: props.modelValue.formData.name, validateOnMount: props.edit });
const { value: repo, errorMessage: repoError } = useField<string>('repo', required('repository'),
  { initialValue: props.modelValue.formData.repo });
const { value: gitRef, errorMessage: branchError } = useField<string>('ref', required('branch'),
  { initialValue: props.modelValue.formData.ref });
const { value: playbook, errorMessage: playbookError } = useField<string>('playbook', required('playbook'),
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
      :label="$t('admin.name')"
      required
      :error-messages="nameError"
    />
    <v-text-field
      v-model="repo"
      :label="$t('admin.profilers.repository')"
      required
      :error-messages="repoError"
    />
    <v-text-field
      v-model="gitRef"
      :label="$t('admin.profilers.branch')"
      required
      :error-messages="branchError"
    />
    <v-text-field
      v-model="playbook"
      :label="$t('admin.profilers.playbook')"
      required
      :error-messages="playbookError"
    />

    <div
      v-if="parameterNames.length"
      class="mt-2"
    >
      <div class="text-label-large mb-1">
        {{ $t('admin.profilers.parameters') }}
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
