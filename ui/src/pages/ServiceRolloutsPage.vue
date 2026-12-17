<script setup lang="ts">
import {computed, onMounted, onUnmounted, ref} from "vue";
import {useI18n} from "vue-i18n";
import {useRouter} from "vue-router";
import {storeToRefs} from "pinia";
import ServiceManagementClient from "@/api/service-management/service-management-client";
import logRequestError from "@/api/restApiHelper";
import type {ServiceRollout} from "@/api/service-management/client";
import OverviewHeading from "@/components/base/OverviewHeading.vue";
import NoItemAvailableNote from "@/components/base/NoItemAvailableNote.vue";
import RowActionsMenu from "@/components/tables/RowActionsMenu.vue";
import {isRolloutInProgress, rolloutProgress, rolloutStateColor} from "@/components/service_rollouts/serviceRollouts";
import {useServiceRolloutActions} from "@/components/service_rollouts/useServiceRolloutActions";
import {useServiceOfferingsStore} from "@/stores/serviceOfferingsStore";

/**
 * Rollouts (fleet update / rollback) visible to the user: their own and those with a target instance they can access,
 * admins see all. Paged by the service, newest first. Refreshes the page while a rollout on it is in progress.
 */
const {t} = useI18n();
const router = useRouter();
const serviceOfferingsStore = useServiceOfferingsStore();
const {serviceOfferingById} = storeToRefs(serviceOfferingsStore);

const rollouts = ref<ServiceRollout[]>([]);
const totalItems = ref(0);
const page = ref(1);
const itemsPerPage = ref(20);
const loading = ref(false);
const loaded = ref(false);
let timer: ReturnType<typeof setInterval> | undefined;

const {actions} = useServiceRolloutActions(() => load());

const headers = computed(() => [
  {title: t('ServiceRollouts.headers.created'), key: 'created', sortable: false},
  {title: t('ServiceRollouts.headers.offering'), key: 'serviceOfferingId', sortable: false},
  {title: t('ServiceRollouts.headers.mode'), key: 'mode', sortable: false},
  {title: t('ServiceRollouts.headers.state'), key: 'state', sortable: false},
  {title: t('ServiceRollouts.headers.progress'), key: 'progress', sortable: false},
  {title: t('ServiceRollouts.headers.actions'), key: 'actions', align: 'center' as const, sortable: false},
]);

function load() {
  loading.value = true;
  ServiceManagementClient.serviceRolloutsApi.getServiceRollouts(undefined, page.value - 1, itemsPerPage.value)
    .then(response => {
      rollouts.value = response.data.items;
      totalItems.value = response.data.totalElements;
      loaded.value = true;
    })
    .catch(logRequestError)
    .finally(() => {
      loading.value = false;
    });
}

function onOptions(options: { page: number; itemsPerPage: number }) {
  page.value = options.page;
  itemsPerPage.value = options.itemsPerPage;
  load();
}

function offeringName(id?: string) {
  return serviceOfferingById.value(id)?.name ?? id?.substring(0, 8);
}

onMounted(() => {
  serviceOfferingsStore.updateStore();
  timer = setInterval(() => {
    if (rollouts.value.some(isRolloutInProgress)) {
      load();
    }
  }, 5000);
});
onUnmounted(() => clearInterval(timer));
</script>

<template>
  <v-container fluid>
    <base-material-card>
      <template #heading>
        <overview-heading :text="t('ServiceRollouts.title')" />
      </template>
      <no-item-available-note
        v-if="loaded && totalItems === 0"
        item="rollouts"
      />
      <v-data-table-server
        v-show="!loaded || totalItems > 0"
        :headers="headers"
        :items="rollouts"
        :items-length="totalItems"
        :items-per-page="itemsPerPage"
        :items-per-page-options="[10, 20, 50, 100]"
        :page="page"
        :loading="loading"
        item-value="id"
        hover
        @update:options="onOptions"
        @click:row="(_event: unknown, row: { item: ServiceRollout }) => router.push(`/services/rollouts/${row.item.id}`)"
      >
        <template #item.created="{ item }">
          {{ new Date(item.created!).toLocaleString() }}
        </template>
        <template #item.serviceOfferingId="{ item }">
          {{ offeringName(item.serviceOfferingId ?? undefined) }}
        </template>
        <template #item.mode="{ item }">
          {{ t(`ServiceRollouts.modes.${item.mode}`) }}
        </template>
        <template #item.state="{ item }">
          <v-chip
            :color="rolloutStateColor(item.state)"
            size="small"
            label
          >
            {{ item.state }}
          </v-chip>
        </template>
        <template #item.progress="{ item }">
          {{ t('ServiceRollouts.progress', rolloutProgress(item)) }}
          <span
            v-if="item.hiddenTargets"
            class="text-caption"
          >({{ t('ServiceRollouts.hiddenTargetsShort', {n: item.hiddenTargets}) }})</span>
        </template>
        <template #item.actions="{ item }">
          <RowActionsMenu :items="actions(item)" />
        </template>
      </v-data-table-server>
    </base-material-card>
  </v-container>
</template>
