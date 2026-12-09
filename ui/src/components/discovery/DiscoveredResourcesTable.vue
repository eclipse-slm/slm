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
        open-delay="1000"
      >
        <template #activator="{ props: tooltipProps }">
          <v-switch
            :model-value="inboxFilter.includeIgnored"
            v-bind="tooltipProps"
            class="mx-8"
            color="primary"
            prepend-icon="mdi-eye-off-outline"
            @update:model-value="value => discoveryStore.setInboxFilter({ includeIgnored: !!value })"
          />
        </template>
      </v-tooltip>

      <v-tooltip
        text="Show only the latest completed job of each driver"
        open-delay="1000"
      >
        <template #activator="{ props: tooltipProps }">
          <v-switch
            :model-value="inboxFilter.onlyLatestJobs"
            v-bind="tooltipProps"
            class="mx-8"
            color="primary"
            prepend-icon="mdi-history"
            @update:model-value="value => discoveryStore.setInboxFilter({ onlyLatestJobs: !!value })"
          />
        </template>
      </v-tooltip>
      <v-tooltip
        text="Remove duplicates (show the most recent result of each device)"
        open-delay="1000"
      >
        <template #activator="{ props: tooltipProps }">
          <v-switch
            :model-value="inboxFilter.removeDuplicates"
            v-bind="tooltipProps"
            class="mx-8"
            color="primary"
            prepend-icon="mdi-content-duplicate"
            @update:model-value="value => discoveryStore.setInboxFilter({ removeDuplicates: !!value })"
          />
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
      <template
        #item.actions="{ item }"
      >
        <div class="d-flex justify-end">
          <action-button
            :type="ActionButtonType.CUSTOM"
            color="secondary"
            :icon="item.ignored ? 'mdi-eye-outline' : 'mdi-eye-off-outline'"
            :title="item.ignored ? 'Show device again' : 'Ignore device'"
            @click.stop="onIgnoreResourceButtonClicked(item)"
          />
          <action-button
            :type="ActionButtonType.DELETE"
            title="Delete discovered resource"
            @click.stop="emit('deleteDiscoveredResources', [item.resultId])"
          />
        </div>
      </template>
    </v-data-table>

    <confirm-dialog
      :show="confirmIgnoreResourceDialog"
      title="Ignore discovered resource"
      :text="resourceSelectedForIgnore?.ignored
        ? `Do you want to show the device '${resourceSelectedForIgnore?.name}' again in the results of all discovery jobs?`
        : `Do you want to ignore the device '${resourceSelectedForIgnore?.name}'? It is hidden in the results of all discovery jobs, also of jobs that run later.`"
      @confirmed="onIgnoreResourceDialogConfirmed"
      @canceled="confirmIgnoreResourceDialog = false"
    />
  </v-container>
</template>

<script setup>
import { ref } from 'vue';
import { useDiscoveryStore } from "@/stores/discoveryStore";
import {storeToRefs} from "pinia";
import ApiState from "@/api/apiState";
import ActionButton from "@/components/base/ActionButton.vue";
import {ActionButtonType} from "@/components/base/ActionButtonType";
import ConfirmDialog from "@/components/base/ConfirmDialog.vue";

const props = defineProps({
  selectedDiscoveredResourceIds: { type: Array, default: undefined }
});

const emit = defineEmits(['selectedDiscoveredResourcesChanged', 'deleteDiscoveredResources'])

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
  { title: '', value: 'actions', sortable: false },
];

const onRowClick = (click, row) => {
  row.toggleSelect({ value: row.item.resultId });
};

const colorRowItem = (row) => {
  if (props.selectedDiscoveredResourceIds.includes(row.item.resultId)) {
    return { class: 'v-data-table__selected' };
  }
};

const resourceSelectedForIgnore = ref(undefined)
const confirmIgnoreResourceDialog = ref(false)
const onIgnoreResourceButtonClicked = (item) => {
  resourceSelectedForIgnore.value = item;
  confirmIgnoreResourceDialog.value = true;
};
const onIgnoreResourceDialogConfirmed = async () => {
  confirmIgnoreResourceDialog.value = false;
  await discoveryStore.ignoreDiscoveredResource(resourceSelectedForIgnore.value.resultId, !resourceSelectedForIgnore.value.ignored);
};

</script>

<style>
tr.v-data-table__selected {
  background: rgb(var(--v-theme-secondary), 0.05) !important;
}
</style>