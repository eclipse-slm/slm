<template>
  <v-alert
    v-if="apiState === ApiState.ERROR"
    type="error"
  >
    {{ t('discovery.loadFailed') }}
  </v-alert>
  <DiscoveryJobsTable v-else />
</template>

<script setup lang="ts">
import {onMounted} from "vue";
import {storeToRefs} from "pinia";
import {useI18n} from "vue-i18n";
import ApiState from "@/api/apiState";
import DiscoveryJobsTable from "@/components/discovery/DiscoveryJobsTable.vue";
import {useDiscoveryStore} from "@/stores/discoveryStore";

const {t} = useI18n();
const discoveryStore = useDiscoveryStore();
const {apiState} = storeToRefs(discoveryStore);

onMounted(() => discoveryStore.updateStore());
</script>
