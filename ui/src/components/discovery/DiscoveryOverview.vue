<script setup lang="ts">
import { computed, ref, watch } from 'vue';
import OverviewHeading from "@/components/base/OverviewHeading.vue";
import NoItemAvailableNote from "@/components/base/NoItemAvailableNote.vue";
import DiscoveredResourcesTable from "@/components/discovery/DiscoveredResourcesTable.vue";
import DiscoverDialog from "@/components/discovery/DiscoverDialog.vue";
import { useDiscoveryStore } from "@/stores/discoveryStore";
import ResourceManagementClient from "@/api/resource-management/resource-management-client";
import OnboardingDialog from "@/components/discovery/OnboardingDialog.vue";
import DiscoveredResourcesDeleteDialog from "@/components/discovery/DiscoveredResourcesDeleteDialog.vue";
import ConfirmDialog from "@/components/base/ConfirmDialog.vue";
import {storeToRefs} from "pinia";
import {useToast} from "vue-toast-notification";
import type { DiscoveredResourceDTO, DiscoveryRequest } from "@/api/resource-management/client";

const $toast = useToast();

const discoveryStore = useDiscoveryStore();
const { drivers, discoveredResources, discoveryJobs, inboxFilter } = storeToRefs(discoveryStore);

const showDiscoverDialog = ref(false);
const showOnboardingDialog = ref(false);
const selectedDiscoveredResourceIds = ref<string[]>([]);
const showDeleteDialog = ref(false);
const showIgnoreDialog = ref(false);
// true: ignore the selected devices, false: show them again
const ignoreAction = ref(true);
const ignoreLoading = ref(false);

const selectedResources = computed(() => discoveredResources.value
    .filter(resource => resource.resultId !== undefined && selectedDiscoveredResourceIds.value.includes(resource.resultId)));
const resultIdsOf = (resources: DiscoveredResourceDTO[]): string[] =>
    resources.map(resource => resource.resultId).filter((id): id is string => id !== undefined);
const selectedNotIgnoredIds = computed(() => resultIdsOf(selectedResources.value.filter(resource => !resource.ignored)));
const selectedIgnoredIds = computed(() => resultIdsOf(selectedResources.value.filter(resource => resource.ignored)));

// Results that are gone after a reload (deleted, ignored, onboarded or filtered out) can not stay selected
watch(discoveredResources, (resources) => {
  const present = new Set(resources.map(resource => resource.resultId));
  selectedDiscoveredResourceIds.value = selectedDiscoveredResourceIds.value.filter(id => present.has(id));
});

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

function openIgnoreDialog(ignored: boolean) {
  ignoreAction.value = ignored;
  showIgnoreDialog.value = true;
}

async function onIgnoreConfirmed() {
  ignoreLoading.value = true;
  try {
    const resultIds = ignoreAction.value ? selectedNotIgnoredIds.value : selectedIgnoredIds.value;
    await discoveryStore.ignoreDiscoveredResources(resultIds, ignoreAction.value);
  } finally {
    ignoreLoading.value = false;
    showIgnoreDialog.value = false;
  }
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

        <template v-else>
          <!-- Actions on the selected results -->
          <v-row
            density="compact"
            class="mx-8 mt-2 align-center"
          >
            <span class="text-medium-emphasis mr-4">
              {{ selectedDiscoveredResourceIds.length }} selected
            </span>
            <v-btn
              id="button-onboard-selected-discovered-resources"
              class="mr-2"
              color="primary"
              prepend-icon="mdi-database-plus"
              :disabled="selectedDiscoveredResourceIds.length === 0"
              @click="showOnboardingDialog = true"
            >
              Onboard
            </v-btn>
            <v-btn
              id="button-ignore-selected-discovered-resources"
              class="mr-2"
              color="secondary"
              prepend-icon="mdi-eye-off-outline"
              :disabled="selectedNotIgnoredIds.length === 0"
              @click="openIgnoreDialog(true)"
            >
              Ignore
            </v-btn>
            <v-btn
              v-if="inboxFilter.includeIgnored"
              id="button-show-selected-discovered-resources"
              class="mr-2"
              color="secondary"
              prepend-icon="mdi-eye-outline"
              :disabled="selectedIgnoredIds.length === 0"
              @click="openIgnoreDialog(false)"
            >
              Show again
            </v-btn>
            <v-btn
              id="button-delete-selected-discovered-resources"
              color="error"
              prepend-icon="mdi-delete"
              :disabled="selectedDiscoveredResourceIds.length === 0"
              @click="showDeleteDialog = true"
            >
              Delete
            </v-btn>
          </v-row>
          <v-row>
            <discovered-resources-table
              :selected-discovered-resource-ids="selectedDiscoveredResourceIds"
              class="mt-0 flex"
              @selected-discovered-resources-changed="onSelectedDiscoveredResourcesChanged"
            />
          </v-row>
        </template>
        <v-fab
          icon="mdi-magnify"
          elevation="5"
          color="primary"
          location="right bottom"
          absolute
          offset
          @click="showDiscoverDialog = true"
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
      :discovered-resources-result-ids="selectedDiscoveredResourceIds"
      @canceled="showDeleteDialog = false"
      @completed="showDeleteDialog = false"
    />
    <confirm-dialog
      :show="showIgnoreDialog"
      :title="ignoreAction ? 'Ignore discovered devices' : 'Show discovered devices again'"
      :text="ignoreAction
        ? `Do you want to ignore ${selectedNotIgnoredIds.length} selected device(s)? They are hidden in the results of all discovery jobs, also of jobs that run later.`
        : `Do you want to show ${selectedIgnoredIds.length} selected device(s) again in the results of all discovery jobs?`"
      :confirm-button-label="ignoreAction ? 'Ignore' : 'Show again'"
      cancel-button-label="Cancel"
      :confirm-loading="ignoreLoading"
      @confirmed="onIgnoreConfirmed"
      @canceled="showIgnoreDialog = false"
    />
    <onboarding-dialog
      :show="showOnboardingDialog"
      :discovered-resources-result-ids="selectedDiscoveredResourceIds"
      @canceled="showOnboardingDialog = false"
      @completed="triggerOnboarding"
    />
  </div>
</template>