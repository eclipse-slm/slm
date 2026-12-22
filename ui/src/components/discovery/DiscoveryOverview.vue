<script setup lang="ts">
import { computed, ref, watch } from 'vue';
import { useI18n } from 'vue-i18n';
import ApiState from '@/api/apiState';
import DiscoveredResourcesTable from "@/components/discovery/DiscoveredResourcesTable.vue";
import ScanButton from "@/components/discovery/ScanButton.vue";
import { useDiscoveryStore } from "@/stores/discoveryStore";
import OnboardingDialog from "@/components/discovery/OnboardingDialog.vue";
import DiscoveredResourcesDeleteDialog from "@/components/discovery/DiscoveredResourcesDeleteDialog.vue";
import ConfirmDialog from "@/components/base/ConfirmDialog.vue";
import {storeToRefs} from "pinia";
import type { DiscoveredResourceDTO } from "@/api/resource-management/client";

const { t } = useI18n();
const discoveryStore = useDiscoveryStore();
const { apiState, discoveredResources, discoveryJobs } = storeToRefs(discoveryStore);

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

function triggerOnboarding() {
  showOnboardingDialog.value = false;
  selectedDiscoveredResourceIds.value = [];
  discoveryStore.updateStore();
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
  <base-page-header
    id="discovery"
    :title="t('discovery.title')"
    :text="t('discovery.text')"
  >
    <scan-button />
  </base-page-header>

  <base-empty-state
    v-if="!hasAnyResults && apiState !== ApiState.LOADING"
    icon="mdi-radar"
    :title="t('discovery.empty')"
    :text="t('discovery.emptyText')"
  />

  <v-card v-if="hasAnyResults">
    <discovered-resources-table v-model="selectedDiscoveredResourceIds" />
  </v-card>

  <!-- Actions on the selected results -->
  <v-card
    v-if="selectedDiscoveredResourceIds.length > 0"
    class="inbox-actions"
    role="toolbar"
    :aria-label="t('discovery.selected', {n: selectedDiscoveredResourceIds.length}, selectedDiscoveredResourceIds.length)"
  >
    <strong>
      {{ t('discovery.selected', {n: selectedDiscoveredResourceIds.length}, selectedDiscoveredResourceIds.length) }}
    </strong>
    <v-btn
      id="button-onboard-selected-discovered-resources"
      color="primary"
      prepend-icon="mdi-plus"
      @click="showOnboardingDialog = true"
    >
      {{ t('discovery.add') }}
    </v-btn>
    <v-btn
      v-if="selectedNotIgnoredIds.length > 0"
      id="button-ignore-selected-discovered-resources"
      prepend-icon="mdi-eye-off-outline"
      @click="openIgnoreDialog(true)"
    >
      {{ t('discovery.ignore') }}
    </v-btn>
    <v-btn
      v-if="selectedIgnoredIds.length > 0"
      id="button-show-selected-discovered-resources"
      prepend-icon="mdi-eye-outline"
      @click="openIgnoreDialog(false)"
    >
      {{ t('discovery.showAgain') }}
    </v-btn>
    <v-btn
      id="button-delete-selected-discovered-resources"
      class="text-error"
      prepend-icon="mdi-delete-outline"
      @click="showDeleteDialog = true"
    >
      {{ t('discovery.delete') }}
    </v-btn>
    <v-btn
      variant="text"
      @click="selectedDiscoveredResourceIds = []"
    >
      {{ t('discovery.clearSelection') }}
    </v-btn>
  </v-card>

  <discovered-resources-delete-dialog
    :show="showDeleteDialog"
    :discovered-resources-result-ids="selectedDiscoveredResourceIds"
    @canceled="showDeleteDialog = false"
    @completed="showDeleteDialog = false"
  />
  <confirm-dialog
    :show="showIgnoreDialog"
    :title="t(ignoreAction ? 'discovery.ignoreTitle' : 'discovery.showTitle')"
    :text="ignoreAction
      ? t('discovery.ignoreText', {n: selectedNotIgnoredIds.length}, selectedNotIgnoredIds.length)
      : t('discovery.showText', {n: selectedIgnoredIds.length}, selectedIgnoredIds.length)"
    :confirm-button-label="t(ignoreAction ? 'discovery.ignore' : 'discovery.showAgain')"
    :cancel-button-label="t('discovery.cancel')"
    :confirm-loading="ignoreLoading"
    width="480"
    @confirmed="onIgnoreConfirmed"
    @canceled="showIgnoreDialog = false"
  />
  <onboarding-dialog
    :show="showOnboardingDialog"
    :discovered-resources-result-ids="selectedDiscoveredResourceIds"
    @canceled="showOnboardingDialog = false"
    @completed="triggerOnboarding"
  />
</template>

<style scoped lang="scss">
.inbox-actions {
  position: sticky;
  bottom: 16px;
  z-index: 5;
  display: flex;
  flex-wrap: wrap;
  gap: 10px;
  align-items: center;
  padding: 12px 18px;
  background: rgb(var(--v-theme-active));

  @media (max-width: 760px) { bottom: calc(72px + env(safe-area-inset-bottom)); }
}
</style>
