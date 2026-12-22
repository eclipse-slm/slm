<template>
  <v-alert
    v-if="instancesStore.apiState === ApiState.ERROR"
    type="error"
  >
    {{ $t('services.loadFailed') }}
  </v-alert>
  <ServiceInstancesOverview />
</template>

<script setup lang="ts">
import {onMounted} from "vue";
import ApiState from "@/api/apiState";
import ServiceInstancesOverview from "@/components/services/ServiceInstancesOverview.vue";
import {useServiceInstancesStore} from "@/stores/serviceInstancesStore";
import {useServiceOfferingsStore} from "@/stores/serviceOfferingsStore";

const instancesStore = useServiceInstancesStore();
const offeringsStore = useServiceOfferingsStore();

onMounted(() => {
  instancesStore.updateStore();
  // Names and newer versions come from the offerings
  offeringsStore.getServiceOfferings();
});
</script>
