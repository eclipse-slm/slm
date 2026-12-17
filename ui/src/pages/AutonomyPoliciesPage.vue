<template>
  <v-container
    id="autonomy-policies"
    fluid
    tag="section"
  >
    <div
      v-if="apiState === ApiState.LOADING || apiState === ApiState.INIT"
      class="text-center"
    >
      <ProgressCircular />
    </div>
    <v-alert
      v-if="apiState === ApiState.ERROR"
      type="error"
      variant="tonal"
    >
      {{ t('drawer.section.services.autonomyPolicies.loadFailed') }}
    </v-alert>

    <autonomy-policies-overview v-if="apiState === ApiState.LOADED || apiState === ApiState.UPDATING" />
  </v-container>
</template>

<script setup lang="ts">
import {onMounted} from "vue";
import {storeToRefs} from "pinia";
import {useI18n} from "vue-i18n";
import ApiState from "@/api/apiState";
import ProgressCircular from "@/components/base/ProgressCircular.vue";
import AutonomyPoliciesOverview from "@/components/autonomy_policies/AutonomyPoliciesOverview.vue";
import {useAutonomyPoliciesStore} from "@/stores/autonomyPoliciesStore";
import {useResourceDevicesStore} from "@/stores/resourceDevicesStore";

const {t} = useI18n();
const store = useAutonomyPoliciesStore();
const {apiState} = storeToRefs(store);
const resourceDevicesStore = useResourceDevicesStore();

onMounted(() => {
    store.loadPolicies();
    // Host names of the resources in scopes and dry runs
    if ((resourceDevicesStore.resources ?? []).length === 0) {
        resourceDevicesStore.getResourcesFromBackend();
    }
});
</script>
