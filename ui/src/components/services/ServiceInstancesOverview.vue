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
    :active="preview?.rowId"
    @open="open"
    @shown="rows => shown = rows"
  />
  <Transition name="slm-preview">
    <ServicePreview
      v-if="preview"
      :row="preview"
      :first="first"
      :last="last"
      @close="close"
      @step="step"
    />
  </Transition>
</template>

<script setup lang="ts">
import {computed, onBeforeUnmount, onMounted, shallowRef} from "vue";
import {useI18n} from "vue-i18n";
import ApiState from "@/api/apiState";
import GatedServiceJobsTable from "@/components/services/GatedServiceJobsTable.vue";
import ServiceInstancesTable from "@/components/services/ServiceInstancesTable.vue";
import ServicePreview from "@/components/services/ServicePreview.vue";
import type {ServiceRow} from "@/components/services/serviceInstances";
import {useGatedJobsStore} from "@/stores/gatedJobsStore";
import {useServiceInstancesStore} from "@/stores/serviceInstancesStore";
import {useListPreview} from "@/utils/useListPreview";

const {t} = useI18n();
const instancesStore = useServiceInstancesStore();
const gatedJobsStore = useGatedJobsStore();

const services = computed(() => instancesStore.services);
const loading = computed(() => instancesStore.apiState === ApiState.LOADING || instancesStore.apiState === ApiState.UPDATING);

// The rows as the table shows them: filtered, sorted, on its current page
const shown = shallowRef<ServiceRow[]>([]);
const {preview, first, last, open, step, close} = useListPreview<ServiceRow>({
  rows: () => (services.value.length > 0 ? shown.value : []),
  key: ({rowId}) => rowId,
  path: ({instance}) => `/services/instances/${instance.id}`,
  activeRow: '.service-row--active',
});

onMounted(() => gatedJobsStore.startPolling());
onBeforeUnmount(() => gatedJobsStore.stopPolling());
</script>
