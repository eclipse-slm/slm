<template>
  <list-editor
    name="volume"
    :title="$t('catalog.wizard.volumes')"
    :model-value="volumes"
    :columns="columns"
    :new-row="() => ({name: '', containerPath: ''})"
    :editable="editable"
    :addable="editable"
    @update:model-value="$emit('update:volumes', $event)"
  />
</template>

<script setup>
import {computed} from 'vue';
import {useI18n} from 'vue-i18n';
import * as yup from 'yup';
import {required, rule} from '@/components/service_offerings/validation';
import ListEditor from '@/components/service_offerings/wizard_service_offering_version/ListEditor.vue';

defineOptions({name: 'DockerContainerVolumeMappings'});
defineProps({
  volumes: {type: Array, default: () => []},
  editable: {type: Boolean, default: false},
});
defineEmits(['update:volumes']);

const {t} = useI18n();
const name = rule(yup.string().required().matches(/.[a-zA-Z0-9_/]/));
const columns = computed(() => [
  {key: 'name', title: t('catalog.wizard.volumeName'), rule: name},
  {key: 'containerPath', title: t('catalog.wizard.containerPath'), placeholder: '/path/in/container', rule: required},
]);
</script>
