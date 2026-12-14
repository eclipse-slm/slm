<script setup lang="ts">

import FirmwareUpdateStatusIcon from "@/components/updates/FirmwareUpdateStatusIcon.vue";
import {onMounted, ref} from "vue";
import {useResourceDevicesStore} from "@/stores/resourceDevicesStore";
import {storeToRefs} from "pinia";
import ProgressCircular from "@/components/base/ProgressCircular.vue";

defineEmits(['click']);

const props = defineProps({
  resourceId: {
    type: String,
    required: true,
  },
});

const resourceDevicesStore = useResourceDevicesStore();
const {firmwareUpdateInformationOfResource} = storeToRefs(resourceDevicesStore)

const loading = ref(false);

onMounted(() => {
  if (!firmwareUpdateInformationOfResource.value(props.resourceId)) {
    loading.value = true;
    resourceDevicesStore.getFirmwareUpdateInformationOfResource(props.resourceId).then(() => {
      loading.value = false;
    }).catch((error) => {
      console.error("Error fetching firmware update information:", error);
      loading.value = false;
    });
  }
});
</script>

<template>
  <div>
    <div v-if="loading">
      <progress-circular
        size="20"
        width="2"
      />
    </div>
    <div v-else>
      <!-- Version and status icon side by side, centered in the column -->
      <div
        v-if="firmwareUpdateInformationOfResource(props.resourceId)"
        class="d-flex align-center justify-center ga-2 cursor-pointer"
        @click="$emit('click')"
      >
        <span>
          {{ firmwareUpdateInformationOfResource(props.resourceId).currentFirmwareVersion?.version }}
        </span>
        <FirmwareUpdateStatusIcon
          :firmware-update-status="firmwareUpdateInformationOfResource(props.resourceId).firmwareUpdateStatus"
          @click="$emit('click')"
        />
      </div>
    </div>
  </div>
</template>

<style scoped>

</style>