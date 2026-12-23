<template>
  <base-empty-state
    v-if="failedToLoad"
    icon="mdi-cloud-alert-outline"
    :title="$t('services.openFailed')"
    :text="$t('services.openFailedText')"
  >
    <v-btn @click="refresh(id)">
      {{ $t('services.retry') }}
    </v-btn>
  </base-empty-state>

  <base-empty-state
    v-else-if="missing"
    icon="mdi-apps"
    :title="$t('services.notFound')"
    :text="$t('services.notFoundText')"
  >
    <v-btn to="/services/instances">
      {{ $t('services.showAll') }}
    </v-btn>
  </base-empty-state>

  <v-skeleton-loader
    v-else-if="!instance || !row"
    type="heading, table-row-divider@6"
  />

  <template v-else>
    <base-page-header
      :title="row.name"
      :back="{title: $t('services.title'), to: '/services/instances'}"
    >
      <template #status>
        <ServiceStatusChips :row="row" />
      </template>
      <template #text>
        <template v-if="row.version">
          {{ row.version }} ·
        </template>
        <TargetLabel :resource-id="instance.resourceId" />
      </template>
      <RowActionsMenu
        :items="actions(row)"
        :tooltip="$t('services.actions')"
      />
    </base-page-header>

    <v-tabs
      :model-value="tab"
      show-arrows
      @update:model-value="value => openTab(value as string)"
    >
      <v-tab
        v-for="key in TABS"
        :id="`service-tab-${key}`"
        :key="key"
        :value="key"
      >
        {{ $t(`services.tab.${key}`) }}
      </v-tab>
    </v-tabs>

    <v-alert
      v-if="failed"
      type="error"
    >
      {{ $t('services.detailsFailed') }}
    </v-alert>

    <v-card
      :key="id"
      class="pa-5"
    >
      <v-progress-linear
        v-if="loading"
        class="mb-4"
        indeterminate
      />
      <ServiceFacts
        v-if="tab === 'overview'"
        :instance="instance"
        :details="details"
      />
      <template v-else-if="tab === 'options'">
        <ServiceInstanceOptions
          v-if="!loading"
          :options="details?.serviceOptions ?? []"
        />
      </template>
      <ServiceInstanceAccess
        v-else-if="tab === 'access'"
        :service-instance-id="id"
      />
      <ServiceInstanceVersions
        v-else-if="tab === 'versions'"
        :service-instance-id="id"
        :version-id="instance.serviceOfferingVersionId"
      />
      <!-- Independent of the details, e.g. of a device that is gone: the log matters most then -->
      <ServiceInstanceChangeLog
        v-else-if="tab === 'changeLog'"
        :service-instance-id="id"
      />
      <ServiceInstanceOrders
        v-else
        :orders="details?.orderHistory ?? []"
      />
    </v-card>

    <ServiceActionDialogs :dialogs="dialogs" />
  </template>
</template>

<script setup lang="ts">
/** Everything about one service. The tab is part of the address (?tab=). */
import {computed, onBeforeUnmount, onMounted, ref, watch} from 'vue';
import {useRoute, useRouter} from 'vue-router';
import logRequestError from '@/api/restApiHelper';
import type {ServiceInstanceDetails} from '@/api/service-management/client';
import ServiceManagementClient from '@/api/service-management/service-management-client';
import ServiceActionDialogs from '@/components/services/ServiceActionDialogs.vue';
import ServiceFacts from '@/components/services/ServiceFacts.vue';
import ServiceStatusChips from '@/components/services/ServiceStatusChips.vue';
import TargetLabel from '@/components/services/TargetLabel.vue';
import ServiceInstanceAccess from '@/components/services/details/ServiceInstanceAccess.vue';
import ServiceInstanceChangeLog from '@/components/services/details/ServiceInstanceChangeLog.vue';
import ServiceInstanceOptions from '@/components/services/details/ServiceInstanceOptions.vue';
import ServiceInstanceOrders from '@/components/services/details/ServiceInstanceOrders.vue';
import ServiceInstanceVersions from '@/components/services/details/ServiceInstanceVersions.vue';
import {useServiceActions} from '@/components/services/useServiceActions';
import {useServiceRows} from '@/components/services/useServiceRows';
import RowActionsMenu from '@/components/tables/RowActionsMenu.vue';
import {useGatedJobsStore} from '@/stores/gatedJobsStore';
import {useServiceInstancesStore} from '@/stores/serviceInstancesStore';
import {useServiceOfferingsStore} from '@/stores/serviceOfferingsStore';

const props = defineProps<{id: string}>();

const TABS = ['overview', 'options', 'access', 'versions', 'changeLog', 'orders'];

const route = useRoute();
const router = useRouter();
const instancesStore = useServiceInstancesStore();
const gatedJobsStore = useGatedJobsStore();
const toRow = useServiceRows();
const {actions, dialogs} = useServiceActions();

const instance = computed(() => instancesStore.services.find(({id}) => id === props.id));
const row = computed(() => instance.value && toRow(instance.value));

// The store may still hold the services of an earlier visit: only a fresh list tells that there is no such service
const refreshed = ref(false);
const refreshFailed = ref(false);
const missing = computed(() => refreshed.value && !instance.value);
const failedToLoad = computed(() => refreshFailed.value && !instance.value);

const tab = computed(() => TABS.find(key => key === route.query.tab) ?? TABS[0]);
const openTab = (key: string) => router.replace({query: key === TABS[0] ? {} : {tab: key}});

const details = ref<ServiceInstanceDetails | null>(null);
const loading = ref(false);
const failed = ref(false);

async function refresh(id: string) {
  refreshed.value = false;
  refreshFailed.value = false;
  const loaded = await instancesStore.updateStore();
  if (props.id === id) {
    refreshed.value = loaded;
    refreshFailed.value = !loaded;
  }
}

/** Number of the last request: only its answer counts. */
let latest = 0;
async function loadDetails(id: string) {
  const request = ++latest;
  loading.value = true;
  failed.value = false;
  try {
    const {data} = await ServiceManagementClient.serviceInstancesApi.getServiceInstanceDetails(id);
    if (request === latest) {
      details.value = data;
    }
  } catch (e) {
    logRequestError(e);
    if (request === latest) {
      failed.value = true;
    }
  } finally {
    if (request === latest) {
      loading.value = false;
    }
  }
}

watch(() => props.id, id => {
  details.value = null;
  void refresh(id);
}, {immediate: true});

// Again after a change of the version: it has other options
watch([() => instance.value?.id, () => instance.value?.serviceOfferingVersionId], ([id]) => {
  if (id) {
    void loadDetails(id);
  }
}, {immediate: true});

// Name, version and available updates come from the offerings
void useServiceOfferingsStore().getServiceOfferings();

onMounted(() => gatedJobsStore.startPolling());
onBeforeUnmount(() => gatedJobsStore.stopPolling());
</script>
