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

/** Rollouts (fleet update / rollback) of the user, admins see all. Refreshes while a rollout is in progress. */
const {t} = useI18n();
const router = useRouter();
const serviceOfferingsStore = useServiceOfferingsStore();
const {serviceOfferingById} = storeToRefs(serviceOfferingsStore);

const rollouts = ref<ServiceRollout[]>([]);
const loaded = ref(false);
let timer: ReturnType<typeof setInterval> | undefined;

const {actions} = useServiceRolloutActions(() => load());

const headers = computed(() => [
  {title: t('ServiceRollouts.headers.created'), key: 'created'},
  {title: t('ServiceRollouts.headers.offering'), key: 'serviceOfferingId'},
  {title: t('ServiceRollouts.headers.mode'), key: 'mode'},
  {title: t('ServiceRollouts.headers.state'), key: 'state'},
  {title: t('ServiceRollouts.headers.progress'), key: 'progress', sortable: false},
  {title: t('ServiceRollouts.headers.actions'), key: 'actions', align: 'center' as const, sortable: false},
]);

function load() {
  ServiceManagementClient.serviceRolloutsApi.getServiceRollouts().then(response => {
    rollouts.value = response.data;
    loaded.value = true;
  }).catch(logRequestError);
}

function offeringName(id?: string) {
  return serviceOfferingById.value(id)?.name ?? id?.substring(0, 8);
}

onMounted(() => {
  serviceOfferingsStore.updateStore();
  load();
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
        v-if="loaded && rollouts.length === 0"
        item="rollouts"
      />
      <v-data-table
        v-else
        :headers="headers"
        :items="rollouts"
        item-value="id"
        hover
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
        </template>
        <template #item.actions="{ item }">
          <RowActionsMenu :items="actions(item)" />
        </template>
      </v-data-table>
    </base-material-card>
  </v-container>
</template>
