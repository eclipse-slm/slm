<template>
  <list-editor
    name="label"
    :title="$t('catalog.wizard.labels')"
    :model-value="labels"
    :columns="columns"
    :new-row="() => ({name: '', value: '', isServiceOption: false})"
    :editable="editable"
    :addable="editable"
    @update:model-value="$emit('update:labels', $event)"
  />
</template>

<script setup>
import {computed} from 'vue';
import {useI18n} from 'vue-i18n';
import {required} from '@/components/service_offerings/validation';
import ListEditor from '@/components/service_offerings/wizard_service_offering_version/ListEditor.vue';

defineOptions({name: 'DockerContainerLabels'});
defineProps({
  labels: {type: Array, default: () => []},
  editable: {type: Boolean, default: false},
});
defineEmits(['update:labels']);

const {t} = useI18n();
const columns = computed(() => [
  {key: 'name', title: t('catalog.wizard.label'), rule: required},
  {key: 'value', title: t('catalog.wizard.value'), rule: required},
]);
</script>
