<template>
  <base-page-header
    :title="t('services.title')"
    :text="t('services.text')"
  >
    <v-btn
      v-if="services.length > 0"
      color="primary"
      prepend-icon="mdi-storefront-outline"
      to="/services/offerings"
    >
      {{ t('services.openCatalog') }}
    </v-btn>
  </base-page-header>

  <!-- Outside the instance list: a waiting deployment has no instance yet -->
  <GatedServiceJobsTable />

  <v-alert
    v-if="requestedId && !selected && !loading"
    type="warning"
    closable
    @click:close="close"
  >
    {{ t('services.notFound') }}
  </v-alert>

  <base-empty-state
    v-if="services.length === 0 && !loading"
    icon="mdi-apps"
    :title="t('services.empty')"
    :text="t('services.emptyText')"
  >
    <v-btn
      color="primary"
      prepend-icon="mdi-storefront-outline"
      to="/services/offerings"
    >
      {{ t('services.openCatalog') }}
    </v-btn>
  </base-empty-state>
  <ServiceInstancesTable
    v-else
    :loading="loading"
    @service-instance-clicked="open"
  />

  <ServiceInstanceDetailsDialog
    :service-instance="selected"
    @closed="close"
  />
</template>

<script setup lang="ts">
import {computed, onBeforeUnmount, onMounted} from "vue";
import {useI18n} from "vue-i18n";
import {useRoute, useRouter} from "vue-router";
import ApiState from "@/api/apiState";
import type {ServiceInstance} from "@/api/service-management/client";
import GatedServiceJobsTable from "@/components/services/GatedServiceJobsTable.vue";
import ServiceInstancesTable from "@/components/services/ServiceInstancesTable.vue";
import ServiceInstanceDetailsDialog from "@/components/services/dialog/ServiceInstanceDetailsDialog.vue";
import {useGatedJobsStore} from "@/stores/gatedJobsStore";
import {useServiceInstancesStore} from "@/stores/serviceInstancesStore";

const {t} = useI18n();
const route = useRoute();
const router = useRouter();
const instancesStore = useServiceInstancesStore();
const gatedJobsStore = useGatedJobsStore();

const services = computed(() => instancesStore.services);
const loading = computed(() => instancesStore.apiState === ApiState.LOADING || instancesStore.apiState === ApiState.UPDATING);

/** The open service is part of the address, so it can be linked (?service=<id>). */
const requestedId = computed(() => route.query.service ? String(route.query.service) : undefined);
const selected = computed(() => services.value.find(service => service.id === requestedId.value) ?? null);

function open(instance: ServiceInstance) {
  router.push({query: {...route.query, service: instance.id}});
}

function close() {
  router.replace({query: {...route.query, service: undefined}});
}

onMounted(() => gatedJobsStore.startPolling());
onBeforeUnmount(() => gatedJobsStore.stopPolling());
</script>
