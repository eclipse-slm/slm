<template>
  <div
    v-if="apiState === ApiState.LOADING || apiState === ApiState.INIT"
    class="text-center"
  >
    <ProgressCircular />
  </div>
  <v-alert
    v-else-if="apiState === ApiState.ERROR"
    type="error"
  >
    {{ t('drawer.section.services.autonomyPolicies.loadFailed') }}
  </v-alert>
  <div
    v-else
    id="autonomy-policies"
    class="slm-page"
  >
    <autonomy-policies-overview />
  </div>
</template>

<script setup lang="ts">
import {onMounted} from "vue";
import {storeToRefs} from "pinia";
import {useI18n} from "vue-i18n";
import ApiState from "@/api/apiState";
import ProgressCircular from "@/components/base/ProgressCircular.vue";
import AutonomyPoliciesOverview from "@/components/autonomy_policies/AutonomyPoliciesOverview.vue";
import {useAutonomyPoliciesStore} from "@/stores/autonomyPoliciesStore";

const {t} = useI18n();
const store = useAutonomyPoliciesStore();
const {apiState} = storeToRefs(store);

onMounted(() => store.loadPolicies());
</script>
