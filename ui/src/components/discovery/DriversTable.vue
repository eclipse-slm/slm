<template>
  <base-page-header
    id="discovery"
    :title="t('discovery.drivers')"
    :text="t('discovery.driversText')"
  />

  <base-empty-state
    v-if="drivers.length === 0 && apiState !== ApiState.LOADING"
    icon="mdi-connection"
    :title="t('discovery.noDriversTitle')"
    :text="t('discovery.noDrivers')"
  />
  <v-card v-else>
    <div class="pa-4">
      <v-text-field
        v-model="search"
        :label="t('discovery.searchDrivers')"
        prepend-inner-icon="mdi-magnify"
        density="compact"
        max-width="420"
        clearable
        hide-details
      />
    </div>
    <v-data-table
      id="table-drivers"
      class="slm-stack"
      :headers="headers"
      :items="drivers"
      :items-per-page="25"
      :hide-default-footer="drivers.length <= 25"
      :cell-props="stackedCells"
      :search="search ?? ''"
      :loading="apiState === ApiState.INIT || apiState === ApiState.LOADING || apiState === ApiState.UPDATING"
    >
      <template #item.name="{ item }">
        <strong>{{ item.name || item.instanceId }}</strong>
      </template>
      <template #item.instanceId="{ item }">
        <span class="mono">{{ item.instanceId }}</span>
      </template>
      <template #item.ipv4Address="{ item }">
        <span class="mono">{{ item.ipv4Address }}</span>
      </template>
    </v-data-table>
  </v-card>
</template>

<script setup lang="ts">
import {computed, ref} from "vue";
import {storeToRefs} from "pinia";
import {useI18n} from "vue-i18n";
import ApiState from "@/api/apiState";
import type {DriverInfo} from "@/api/resource-management/client";
import {useDiscoveryStore} from "@/stores/discoveryStore";
import {stackedCells} from "@/utils/stackedCells";

defineProps<{ drivers: DriverInfo[] }>();

const {t} = useI18n();
const {apiState} = storeToRefs(useDiscoveryStore());
const search = ref<string | null>('');

const headers = computed(() => ['name', 'vendorName', 'version', 'instanceId', 'ipv4Address', 'portNumber']
  .map(key => ({title: t(`discovery.driverColumn.${key}`), key})));
</script>
