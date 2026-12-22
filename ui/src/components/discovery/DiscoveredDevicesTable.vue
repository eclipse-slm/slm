<template>
  <v-data-table
    class="slm-stack"
    :headers="headers"
    :cell-props="stackedCells"
    item-value="resultId"
    :items-per-page="10"
    :hide-default-footer="$attrs['items-per-page'] === undefined && devices.length <= 10"
    :items="devices"
  >
    <template #item.name="{ item }">
      <strong>{{ item.name || item.ipAddress || '–' }}</strong>
      <base-status-chip
        v-if="item.ignored"
        class="ml-2"
        icon="mdi-eye-off-outline"
        :text="t('discovery.ignored')"
      />
    </template>
    <template #item.ipAddress="{ item }">
      <span class="mono">{{ item.ipAddress }}</span>
    </template>
    <template #item.macAddress="{ item }">
      <span class="mono">{{ item.macAddress }}</span>
    </template>
  </v-data-table>
</template>

<script setup lang="ts">
import {computed} from "vue";
import {useI18n} from "vue-i18n";
import type {DiscoveredResourceDTO} from "@/api/resource-management/client";
import {stackedCells} from "@/utils/stackedCells";

/** Devices a scan has found; further attributes go to the table (selection, search, paging). */
const props = withDefaults(defineProps<{
  devices: DiscoveredResourceDTO[];
  columns?: (keyof DiscoveredResourceDTO)[];
}>(), {
  columns: () => ['name', 'productName', 'manufacturerName', 'serialNumber', 'ipAddress', 'macAddress', 'firmwareVersion'],
});

const {t} = useI18n();
const headers = computed(() => props.columns.map(key => ({title: t(`discovery.column.${key}`), key})));
</script>
