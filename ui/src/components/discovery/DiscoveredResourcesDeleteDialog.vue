<script setup lang="ts">
import {computed, PropType, ref, toRef, watch} from "vue";
import {useDiscoveryStore} from "@/stores/discoveryStore";
import {storeToRefs} from "pinia";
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

const tableHeaders = [
  { title: "Name", value: "name" },
  { title: "Product", value: "productName" },
  { title: "Serial number", value: "serialNumber" },
  { title: "IP address", value: "ipAddress" },
];

const discoveredResources = computed(() =>
    props.discoveredResourcesResultIds
        .map(resultId => discoveredResourceByResultId.value(resultId))
        .filter(Boolean)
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
    title="Delete discovered resources"
    cancel-button-label="Cancel"
    confirm-button-label="Delete"
    width="35%"
    :attention="true"
    :confirm-loading="loading"
    @canceled="emit('canceled')"
    @confirmed="onConfirmButtonClicked"
  >
    <template #content>
      <v-container>
        Do you want to delete the following discovered resources? Their discovery jobs are kept.
        <v-data-table
          :headers="tableHeaders"
          :items="discoveredResources"
          hide-default-footer
          items-per-page="-1"
        />
        <v-checkbox
          v-model="allOccurrences"
          density="compact"
          hide-details
          label="Also delete the results of these devices in all other discovery jobs"
        />
        <div class="text-caption text-medium-emphasis">
          Deleted devices show up again when a later discovery job finds them. To hide a device permanently, ignore it.
        </div>
      </v-container>
    </template>
  </confirm-dialog>
</template>
