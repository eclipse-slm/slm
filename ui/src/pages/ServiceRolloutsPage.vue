<script setup lang="ts">
import {computed, onMounted, onUnmounted, ref} from "vue";
import {useI18n} from "vue-i18n";
import {useRouter} from "vue-router";
import ServiceManagementClient from "@/api/service-management/service-management-client";
import logRequestError from "@/api/restApiHelper";
import type {ServiceRollout} from "@/api/service-management/client";
import RowActionsMenu from "@/components/tables/RowActionsMenu.vue";
import RolloutProgressBar from "@/components/service_rollouts/RolloutProgressBar.vue";
import RolloutStateChip from "@/components/service_rollouts/RolloutStateChip.vue";
import ServiceRolloutCancelDialog from "@/components/service_rollouts/ServiceRolloutCancelDialog.vue";
import ServiceRolloutDialog from "@/components/service_rollouts/ServiceRolloutDialog.vue";
import {isRolloutInProgress} from "@/components/service_rollouts/serviceRollouts";
import {useServiceRolloutActions} from "@/components/service_rollouts/useServiceRolloutActions";
import {offeringVersion} from "@/components/services/serviceInstances";
import {useServiceOfferingsStore} from "@/stores/serviceOfferingsStore";
import {formatDateTime} from "@/utils/dateUtils";

/**
 * Rollouts (fleet update / rollback) visible to the user: their own and those with a target instance they can access,
 * admins see all. Paged by the service, newest first. Refreshes the page while a rollout on it is in progress.
 */
const {t} = useI18n();
const router = useRouter();
const offeringsStore = useServiceOfferingsStore();

const rollouts = ref<ServiceRollout[]>([]);
const totalItems = ref(0);
const page = ref(1);
const itemsPerPage = ref(20);
const loading = ref(false);
const loaded = ref(false);
const failed = ref(false);
const newDialog = ref(false);
let timer: ReturnType<typeof setInterval> | undefined;

const {actions, toCancel, confirmCancel} = useServiceRolloutActions(() => load());

const headers = computed(() => [
  column('serviceOfferingId', 'offering'),
  column('progress', 'progress'),
  column('state', 'state'),
  column('created', 'created'),
  {title: '', key: 'actions', align: 'end' as const, sortable: false},
]);

function column(key: string, text: string) {
  const title = t(`ServiceRollouts.headers.${text}`);
  return {title, key, sortable: false, cellProps: {'data-label': title}};
}

function load() {
  loading.value = true;
  ServiceManagementClient.serviceRolloutsApi.getServiceRollouts(undefined, page.value - 1, itemsPerPage.value)
    .then(response => {
      rollouts.value = response.data.items;
      totalItems.value = response.data.totalElements;
      loaded.value = true;
      failed.value = false;
    })
    .catch(e => {
      failed.value = true;
      logRequestError(e);
    })
    .finally(() => {
      loading.value = false;
    });
}

function onOptions(options: { page: number; itemsPerPage: number }) {
  page.value = options.page;
  itemsPerPage.value = options.itemsPerPage;
  load();
}

function offeringName(rollout: ServiceRollout) {
  return offeringsStore.serviceOfferingById(rollout.serviceOfferingId)?.name ?? rollout.serviceOfferingId?.substring(0, 8);
}

function operation(rollout: ServiceRollout) {
  const version = offeringVersion(
    offeringsStore.serviceOfferingById(rollout.serviceOfferingId), rollout.targetServiceOfferingVersionId)?.version;
  return [t(`ServiceRollouts.modes.${rollout.mode}`), version].filter(Boolean).join(' ');
}

onMounted(() => {
  offeringsStore.getServiceOfferings();
  timer = setInterval(() => {
    if (rollouts.value.some(isRolloutInProgress)) {
      load();
    }
  }, 5000);
});
onUnmounted(() => clearInterval(timer));
</script>

<template>
  <base-page-header
    :title="t('ServiceRollouts.title')"
    :text="t('rollouts.text')"
  >
    <v-btn
      color="primary"
      prepend-icon="mdi-plus"
      @click="newDialog = true"
    >
      {{ t('rollouts.new') }}
    </v-btn>
  </base-page-header>

  <v-alert
    v-if="failed"
    type="error"
  >
    {{ t('rollouts.loadFailed') }}
  </v-alert>

  <base-empty-state
    v-if="loaded && totalItems === 0"
    icon="mdi-arrow-up-circle-outline"
    :title="t('rollouts.empty')"
    :text="t('rollouts.emptyText')"
  />
  <v-card v-show="!loaded || totalItems > 0">
    <v-data-table-server
      class="slm-stack rollouts-table"
      :headers="headers"
      :items="rollouts"
      :items-length="totalItems"
      :items-per-page="itemsPerPage"
      :items-per-page-options="[10, 20, 50, 100]"
      :page="page"
      :loading="loading && !loaded"
      item-value="id"
      @update:options="onOptions"
      @click:row="(_event: unknown, row: { item: ServiceRollout }) => router.push(`/services/rollouts/${row.item.id}`)"
    >
      <template #item.serviceOfferingId="{ item }">
        <router-link
          class="rollouts-table__name"
          :to="`/services/rollouts/${item.id}`"
          @click.stop
        >
          {{ offeringName(item) }}
        </router-link>
        <div class="text-muted">
          {{ operation(item) }}
        </div>
      </template>
      <template #item.created="{ item }">
        {{ formatDateTime(item.created) }}
      </template>
      <template #item.state="{ item }">
        <RolloutStateChip :state="item.state" />
      </template>
      <template #item.progress="{ item }">
        <RolloutProgressBar :rollout="item" />
      </template>
      <template #item.actions="{ item }">
        <RowActionsMenu
          :items="actions(item)"
          :tooltip="t('ServiceRollouts.headers.actions')"
        />
      </template>
    </v-data-table-server>
  </v-card>

  <ServiceRolloutDialog
    :show="newDialog"
    @closed="newDialog = false"
  />
  <ServiceRolloutCancelDialog
    :rollout="toCancel"
    @canceled="toCancel = null"
    @confirmed="confirmCancel"
  />
</template>

<style scoped>
.rollouts-table :deep(tbody tr) {
  cursor: pointer;
}

.rollouts-table__name {
  font-weight: 600;
  text-decoration: none;
}
</style>
