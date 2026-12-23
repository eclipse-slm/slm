<template>
  <list-editor
    name="environment-variable"
    :title="subheader ?? $t('catalog.wizard.environment')"
    :model-value="environmentVariables"
    :columns="columns"
    :new-row="() => ({key: '', value: '', isServiceOption: false})"
    :editable="editable"
    :addable="addable"
    @update:model-value="$emit('update:environmentVariables', $event)"
  />
</template>

<script setup>
import {computed} from 'vue';
import {useI18n} from 'vue-i18n';
import * as yup from 'yup';
import {required, rule} from '@/components/service_offerings/validation';
import ListEditor from '@/components/service_offerings/wizard_service_offering_version/ListEditor.vue';

defineOptions({name: 'DockerContainerConfigEnvironment'});
defineProps({
  environmentVariables: {type: Array, default: () => []},
  editable: {type: Boolean, default: false},
  addable: {type: Boolean, default: false},
  subheader: {type: String, default: undefined},
});
defineEmits(['update:environmentVariables']);

const {t} = useI18n();
const name = rule(yup.string().required().matches(/.[a-zA-Z0-9_/]/));
const columns = computed(() => [
  {key: 'key', title: t('catalog.wizard.key'), rule: name},
  {key: 'value', title: t('catalog.wizard.value'), rule: required},
]);
</script>
