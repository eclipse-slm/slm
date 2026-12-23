<template>
  <v-alert
    v-if="apiState === ApiState.ERROR"
    type="error"
  >
    {{ t('discovery.loadFailed') }}
  </v-alert>
  <DriversTable
    v-else
    :drivers="drivers"
  />
</template>

<script setup lang="ts">
import {onMounted} from "vue";
import {storeToRefs} from "pinia";
import {useI18n} from "vue-i18n";
import ApiState from "@/api/apiState";
import DriversTable from "@/components/discovery/DriversTable.vue";
import {useDiscoveryStore} from "@/stores/discoveryStore";

const {t} = useI18n();
const discoveryStore = useDiscoveryStore();
const {apiState, drivers} = storeToRefs(discoveryStore);

onMounted(() => discoveryStore.updateStore());
</script>
