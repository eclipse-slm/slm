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
import {onBeforeRouteUpdate} from "vue-router";
import ApiState from "@/api/apiState";
import {redirectToService} from "@/app/routes";
import ServiceInstancesOverview from "@/components/services/ServiceInstancesOverview.vue";
import {useServiceInstancesStore} from "@/stores/serviceInstancesStore";
import {useServiceOfferingsStore} from "@/stores/serviceOfferingsStore";

const instancesStore = useServiceInstancesStore();
const offeringsStore = useServiceOfferingsStore();

// An older link followed while the list is open does not enter the route again
onBeforeRouteUpdate(redirectToService);

onMounted(() => {
  instancesStore.updateStore();
  // Names and newer versions come from the offerings
  offeringsStore.getServiceOfferings();
});
</script>
