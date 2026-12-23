<template>
  <v-btn
    color="primary"
    prepend-icon="mdi-radar"
    @click="showDialog = true"
  >
    {{ t('discovery.scan') }}
  </v-btn>
  <discover-dialog
    :show="showDialog"
    :drivers="drivers"
    @canceled="showDialog = false"
    @completed="startScan"
  />
</template>

<script setup lang="ts">
import {ref} from "vue";
import {storeToRefs} from "pinia";
import {useI18n} from "vue-i18n";
import logRequestError from "@/api/restApiHelper";
import ResourceManagementClient from "@/api/resource-management/resource-management-client";
import type {DiscoveryRequest, DriverInfo} from "@/api/resource-management/client";
import DiscoverDialog from "@/components/discovery/DiscoverDialog.vue";
import {useDiscoveryStore} from "@/stores/discoveryStore";
import {requestErrorText} from "@/utils/bulkRun";
import {useToast} from "@/utils/toast";

/** Starts a scan of the network with one of the drivers. */
const {t} = useI18n();
const $toast = useToast();
const discoveryStore = useDiscoveryStore();
const {drivers} = storeToRefs(discoveryStore);
const showDialog = ref(false);

async function startScan(driver: DriverInfo, request: DiscoveryRequest) {
  showDialog.value = false;
  $toast.info(t('discovery.scanStarted', {driver: driver.name || driver.instanceId}));
  try {
    await ResourceManagementClient.discoveryApi.discover(driver.instanceId!, request);
  } catch (e) {
    $toast.error(t('discovery.scanFailed', {reason: requestErrorText(e)}));
    logRequestError(e);
  }
}
</script>
