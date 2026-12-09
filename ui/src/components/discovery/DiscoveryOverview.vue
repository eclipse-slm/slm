<script setup lang="ts">
import { computed, ref } from 'vue';
import OverviewHeading from "@/components/base/OverviewHeading.vue";
import NoItemAvailableNote from "@/components/base/NoItemAvailableNote.vue";
import DiscoveredResourcesTable from "@/components/discovery/DiscoveredResourcesTable.vue";
import DiscoverDialog from "@/components/discovery/DiscoverDialog.vue";
import { useDiscoveryStore } from "@/stores/discoveryStore";
import ResourceManagementClient from "@/api/resource-management/resource-management-client";
import OnboardingDialog from "@/components/discovery/OnboardingDialog.vue";
import DiscoveredResourcesDeleteDialog from "@/components/discovery/DiscoveredResourcesDeleteDialog.vue";
import {storeToRefs} from "pinia";
import {useToast} from "vue-toast-notification";
import type { DiscoveryRequest } from "@/api/resource-management/client";

const $toast = useToast();

const discoveryStore = useDiscoveryStore();
const { drivers, discoveredResources, discoveryJobs } = storeToRefs(discoveryStore);

const showDiscoverDialog = ref(false);
const showOnboardingDialog = ref(false);
const selectedDiscoveredResourceIds = ref<string[]>([]);
const showDeleteDialog = ref(false);
const resultIdsToDelete = ref<string[]>([]);

// The table (with its filter switches) stays visible as long as any job has results, also if the filters hide all of
// them (e.g. all devices ignored), so that the filters can be switched back
const hasAnyResults = computed(() =>
    discoveredResources.value.length > 0
    || discoveryJobs.value.some(job => (job.discoveryResult?.length ?? 0) > 0)
);

function triggerDiscovery(driver, filterValues: DiscoveryRequest['filterValues'], optionValues: DiscoveryRequest['optionValues']) {
  showDiscoverDialog.value = false;
  const discoveryRequest: DiscoveryRequest = {
    filterValues,
    optionValues
  };
  ResourceManagementClient.discoveryApi.discover(driver.instanceId, discoveryRequest);
  $toast.info(`Discovery job started by driver '${driver.instanceId}'`);
}

function triggerOnboarding() {
  showOnboardingDialog.value = false;
  selectedDiscoveredResourceIds.value = [];
  discoveryStore.updateStore();
}

function onSelectedDiscoveredResourcesChanged(ids: string[]) {
  selectedDiscoveredResourceIds.value = ids;
}

function openDeleteDialog(resultIds: string[]) {
  resultIdsToDelete.value = resultIds;
  showDeleteDialog.value = true;
}

function onDeleteCompleted() {
  showDeleteDialog.value = false;
  // Results that are gone can not stay selected
  const deleted = new Set(resultIdsToDelete.value);
  selectedDiscoveredResourceIds.value = selectedDiscoveredResourceIds.value.filter(id => !deleted.has(id)
      && discoveredResources.value.some(resource => resource.resultId === id));
  resultIdsToDelete.value = [];
}
</script>

<template>
  <div>
    <base-material-card>
      <template #heading>
        <overview-heading text="Discovery" />
      </template>
      <v-card-text>
        <no-item-available-note
          v-if="!hasAnyResults"
          item="discovered resources"
        />

        <v-row v-else>
          <discovered-resources-table
            :selected-discovered-resource-ids="selectedDiscoveredResourceIds"
            class="mt-0 flex"
            @selected-discovered-resources-changed="onSelectedDiscoveredResourcesChanged"
            @delete-discovered-resources="openDeleteDialog"
          />
        </v-row>
        <v-fab
          icon="mdi-magnify"
          elevation="5"
          color="primary"
          location="right bottom"
          absolute
          offset
          @click="showDiscoverDialog = true"
        />
        <v-fab
          icon="mdi-database-plus"
          class="mx-16"
          color="primary"
          location="right bottom"
          absolute
          offset
          appear
          :active="selectedDiscoveredResourceIds.length > 0"
          @click="showOnboardingDialog = true"
        />
        <v-fab
          id="button-delete-selected-discovered-resources"
          icon="mdi-delete"
          style="margin-right: 128px;"
          color="error"
          location="right bottom"
          absolute
          offset
          appear
          :active="selectedDiscoveredResourceIds.length > 0"
          @click="openDeleteDialog(selectedDiscoveredResourceIds)"
        />
      </v-card-text>
    </base-material-card>

    <discover-dialog
      :show="showDiscoverDialog"
      :drivers="drivers"
      @canceled="showDiscoverDialog = false"
      @completed="triggerDiscovery"
    />
    <discovered-resources-delete-dialog
      :show="showDeleteDialog"
      :discovered-resources-result-ids="resultIdsToDelete"
      @canceled="showDeleteDialog = false"
      @completed="onDeleteCompleted"
    />
    <onboarding-dialog
      :show="showOnboardingDialog"
      :discovered-resources-result-ids="selectedDiscoveredResourceIds"
      @canceled="showOnboardingDialog = false"
      @completed="triggerOnboarding"
    />
  </div>
</template>