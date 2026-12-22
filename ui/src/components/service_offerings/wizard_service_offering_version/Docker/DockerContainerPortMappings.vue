<template>
  <list-editor
    name="port-mapping"
    :title="$t('catalog.wizard.ports')"
    :model-value="portMappings"
    :columns="columns"
    :new-row="() => ({hostPort: '', containerPort: '', protocol: '', isServiceOption: false})"
    :editable="editable"
    :addable="editable"
    @update:model-value="$emit('update:portMappings', $event)"
  >
    <template #head>
      <th>{{ $t('catalog.wizard.protocol') }}</th>
    </template>
    <template #cells="{row}">
      <td :data-label="$t('catalog.wizard.protocol')">
        <v-btn-toggle
          :model-value="row.protocol"
          color="secondary"
          density="compact"
          variant="outlined"
          @update:model-value="row.protocol = $event ?? ''"
        >
          <v-btn value="TCP">
            TCP
          </v-btn>
          <v-btn value="UDP">
            UDP
          </v-btn>
        </v-btn-toggle>
      </td>
    </template>
  </list-editor>
</template>

<script setup>
import {computed} from 'vue';
import {useI18n} from 'vue-i18n';
import * as yup from 'yup';
import {rule} from '@/components/service_offerings/validation';
import ListEditor from '@/components/service_offerings/wizard_service_offering_version/ListEditor.vue';

defineOptions({name: 'DockerContainerPortMappings'});
defineProps({
  portMappings: {type: Array, default: () => []},
  editable: {type: Boolean, default: false},
});
defineEmits(['update:portMappings']);

const {t} = useI18n();
const port = rule(yup.number().required().min(1).max(65536));
const columns = computed(() => [
  {key: 'hostPort', title: t('catalog.wizard.hostPort'), rule: port},
  {key: 'containerPort', title: t('catalog.wizard.containerPort'), rule: port},
]);
</script>
