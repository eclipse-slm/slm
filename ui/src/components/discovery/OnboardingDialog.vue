<template>
  <confirm-dialog
    :show="active"
    :title="t('discovery.addTitle')"
    :cancel-button-label="t('discovery.cancel')"
    :confirm-button-label="t('discovery.add')"
    :confirm-loading="loading"
    width="720"
    @canceled="closeDialog"
    @confirmed="onConfirmButtonClicked"
  >
    <template #content>
      <p class="mb-4">
        {{ t('discovery.addText') }}
      </p>
      <OwnerGroupSelect v-model="ownerGroup" />
      <discovered-devices-table
        :devices="discoveredResources"
        :columns="['name', 'productName', 'manufacturerName', 'serialNumber']"
      />
    </template>
  </confirm-dialog>
</template>

<script setup lang="ts">
import {ref, toRef, computed, PropType} from "vue";
import ResourceManagementClient from "@/api/resource-management/resource-management-client";
import {useDiscoveryStore} from "@/stores/discoveryStore";
import {storeToRefs} from "pinia";
import {useI18n} from "vue-i18n";
import logRequestError from "@/api/restApiHelper";
import DiscoveredDevicesTable from "@/components/discovery/DiscoveredDevicesTable.vue";
import {requestErrorText} from "@/utils/bulkRun";
import {useToast} from "@/utils/toast";
import ConfirmDialog from "@/components/base/ConfirmDialog.vue";
import {useUserStore} from "@/stores/userStore";
import OwnerGroupSelect from "@/components/user/OwnerGroupSelect.vue";

const props = defineProps({
  show: {
    type: Boolean,
    default: false
  },
  discoveredResourcesResultIds: {
    type: Array as PropType<string[]>,
    default: () => []
  }
});

const emit = defineEmits(['canceled', 'completed']);

const {t} = useI18n();
const $toast = useToast();
const loading = ref(false);
const userStore = useUserStore();
const ownerGroup = ref<string | undefined>(undefined);
const discoveryStore = useDiscoveryStore();
const { discoveredResourceByResultId } = storeToRefs(discoveryStore);

const active = toRef(props, 'show');

const discoveredResources = computed(() =>
    props.discoveredResourcesResultIds
        .map((id: string) => discoveredResourceByResultId.value(id))
        .filter(resource => resource !== undefined)
);

function closeDialog() {
  emit('canceled');
}

async function onConfirmButtonClicked() {
  loading.value = true;
  try {
    await ResourceManagementClient.discoveryApi.onboardDiscoveredResources({
      resultIds: props.discoveredResourcesResultIds,
      fullPathOwnerUserGroupId: ownerGroup.value ?? userStore.fullPathUserGroupId,
    });
    emit('completed');
  } catch (e) {
    $toast.error(t('discovery.addFailed', {reason: requestErrorText(e)}));
    logRequestError(e);
  } finally {
    loading.value = false;
  }
}
</script>
