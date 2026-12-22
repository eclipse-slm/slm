<script setup lang="ts">
import {computed, PropType, ref, toRef, watch} from "vue";
import {useDiscoveryStore} from "@/stores/discoveryStore";
import {storeToRefs} from "pinia";
import {useI18n} from "vue-i18n";
import DiscoveredDevicesTable from "@/components/discovery/DiscoveredDevicesTable.vue";
import ConfirmDialog from "@/components/base/ConfirmDialog.vue";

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
const discoveryStore = useDiscoveryStore();
const { discoveredResourceByResultId } = storeToRefs(discoveryStore);

const active = toRef(props, 'show');
const loading = ref(false);
// Default: remove the devices from all jobs, otherwise an older result of the same device shows up instead
const allOccurrences = ref(true);

watch(active, (show) => {
  if (show) {
    allOccurrences.value = true;
  }
});

const discoveredResources = computed(() =>
    props.discoveredResourcesResultIds
        .map(resultId => discoveredResourceByResultId.value(resultId))
        .filter(resource => resource !== undefined)
);

async function onConfirmButtonClicked() {
  loading.value = true;
  try {
    await discoveryStore.deleteDiscoveredResources(props.discoveredResourcesResultIds, allOccurrences.value);
  } finally {
    loading.value = false;
  }
  emit('completed');
}
</script>

<template>
  <confirm-dialog
    :show="active"
    :title="t('discovery.deleteTitle')"
    :cancel-button-label="t('discovery.cancel')"
    :confirm-button-label="t('discovery.delete')"
    width="720"
    :attention="true"
    :confirm-loading="loading"
    @canceled="emit('canceled')"
    @confirmed="onConfirmButtonClicked"
  >
    <template #content>
      <p>{{ t('discovery.deleteText') }}</p>
      <discovered-devices-table
        :devices="discoveredResources"
        :columns="['name', 'productName', 'serialNumber', 'ipAddress']"
      />
      <v-checkbox
        v-model="allOccurrences"
        density="compact"
        hide-details
        :label="t('discovery.allOccurrences')"
      />
      <p class="text-muted">
        {{ t('discovery.deleteHint') }}
      </p>
    </template>
  </confirm-dialog>
</template>
