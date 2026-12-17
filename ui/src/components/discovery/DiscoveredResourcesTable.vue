<template>
  <v-container fluid>
    <v-row
      density="compact"
      class="ml-8 mb-8 align-center"
    >
      <v-text-field
        v-model="searchDiscoveredResources"
        label="Search discovered resources"
        append-inner-icon="mdi-magnify"
        clearable
        variant="underlined"
      />
      <v-spacer />
      <v-tooltip
        text="Show ignored resources"
        open-delay="500"
        location="bottom"
      >
        <template #activator="{ props: tooltipProps }">
          <div
            v-bind="tooltipProps"
            class="mx-8"
          >
            <v-switch
              :model-value="inboxFilter.includeIgnored"
              class="mx-0"
              color="primary"
              prepend-icon="mdi-eye-off-outline"
              @update:model-value="value => discoveryStore.setInboxFilter({ includeIgnored: !!value })"
            />
          </div>
        </template>
      </v-tooltip>

      <v-tooltip
        text="Show only the latest completed job of each driver"
        open-delay="500"
        location="bottom"
      >
        <template #activator="{ props: tooltipProps }">
          <div
            v-bind="tooltipProps"
            class="mx-8"
          >
            <v-switch
              :model-value="inboxFilter.onlyLatestJobs"
              class="mx-0"
              color="primary"
              prepend-icon="mdi-history"
              @update:model-value="value => discoveryStore.setInboxFilter({ onlyLatestJobs: !!value })"
            />
          </div>
        </template>
      </v-tooltip>
      <v-tooltip
        text="Remove duplicates (show the most recent result of each device)"
        open-delay="500"
        location="bottom"
      >
        <template #activator="{ props: tooltipProps }">
          <div
            v-bind="tooltipProps"
            class="mx-8"
          >
            <v-switch
              :model-value="inboxFilter.removeDuplicates"
              class="mx-0"
              color="primary"
              prepend-icon="mdi-content-duplicate"
              @update:model-value="value => discoveryStore.setInboxFilter({ removeDuplicates: !!value })"
            />
          </div>
        </template>
      </v-tooltip>
    </v-row>
    <v-data-table
      id="table-discovered-resources"
      :model-value="props.selectedDiscoveredResourceIds"
      :headers="tableHeaders"
      :items="discoveredResources"
      :search="searchDiscoveredResources"
      item-key="resultId"
      item-value="resultId"
      show-select
      :row-props="colorRowItem"
      :loading="apiState === ApiState.LOADING || apiState === ApiState.UPDATING"
      @update:model-value="val => emit('selectedDiscoveredResourcesChanged', val)"
      @click:row="onRowClick"
    >
      <template #item.name="{ item }">
        {{ item.name }}
        <v-chip
          v-if="item.ignored"
          size="x-small"
          class="ml-2"
          prepend-icon="mdi-eye-off-outline"
        >
          ignored
        </v-chip>
      </template>
    </v-data-table>
  </v-container>
</template>

<script setup>
import { ref } from 'vue';
import { useDiscoveryStore } from "@/stores/discoveryStore";
import {storeToRefs} from "pinia";
import ApiState from "@/api/apiState";

const props = defineProps({
  selectedDiscoveredResourceIds: { type: Array, default: undefined }
});

const emit = defineEmits(['selectedDiscoveredResourcesChanged'])

const discoveryStore = useDiscoveryStore();
const { discoveredResources, apiState, inboxFilter } = storeToRefs(discoveryStore);

const searchDiscoveredResources = ref(undefined);

const tableHeaders = [
  { title: 'Name', key: 'name', value: 'name' },
  { title: 'Product', key: 'productName', value: 'productName' },
  { title: 'Manufacturer', key: 'manufacturerName', value: 'manufacturerName' },
  { title: 'Serial number', key: 'serialNumber', value: 'serialNumber' },
  { title: 'IP address', key: 'ipAddress', value: 'ipAddress' },
  { title: 'MAC address ', key: 'macAddress', value: 'macAddress' },
  { title: 'Firmware version', key: 'firmwareVersion', value: 'firmwareVersion' },
];

const onRowClick = (click, row) => {
  row.toggleSelect({ value: row.item.resultId });
};

const colorRowItem = (row) => {
  if (props.selectedDiscoveredResourceIds.includes(row.item.resultId)) {
    return { class: 'v-data-table__selected' };
  }
};

</script>

<style>
tr.v-data-table__selected {
  background: rgb(var(--v-theme-secondary), 0.05) !important;
}
</style>