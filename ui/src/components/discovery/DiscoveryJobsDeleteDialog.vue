<script setup lang="ts">
import {type PropType, ref, toRef} from "vue";
import {useI18n} from "vue-i18n";
import ResourceManagementClient from "@/api/resource-management/resource-management-client";
import {useDiscoveryStore} from "@/stores/discoveryStore";
import ConfirmDialog from "@/components/base/ConfirmDialog.vue";
import logRequestError from "@/api/restApiHelper";

const props = defineProps({
  show: {
    type: Boolean,
    default: false
  },
  discoveryJobIds: {
    type: Array as PropType<string[]>,
    default: () => []
  }
});

const emit = defineEmits(['canceled', 'completed']);

const discoveryStore = useDiscoveryStore();
const {t} = useI18n();

const active = toRef(props, 'show');
const loading = ref(false)

function closeDialog() {
  emit('canceled');
}

async function onConfirmButtonClicked() {
  loading.value = true;
  await Promise.allSettled(
      props.discoveryJobIds.map(discoveryJobId =>
          ResourceManagementClient.discoveryApi.deleteDiscoveryJob(discoveryJobId).catch(logRequestError)
      )
  );
  loading.value = false;
  discoveryStore.updateStore()
  emit('completed');
}
</script>

<template>
  <confirm-dialog
    :show="active"
    :title="t('discovery.deleteScansTitle', {n: discoveryJobIds.length}, discoveryJobIds.length)"
    :text="t('discovery.deleteScansText')"
    :cancel-button-label="t('discovery.cancel')"
    :confirm-button-label="t('discovery.delete')"
    :confirm-loading="loading"
    width="480"
    :attention="true"
    @canceled="closeDialog"
    @confirmed="onConfirmButtonClicked"
  />
</template>
