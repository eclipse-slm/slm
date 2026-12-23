<template>
  <v-skeleton-loader
    v-if="!ready"
    type="heading, card, card"
  />

  <template v-else-if="showGuide">
    <base-page-header
      :title="$t('dashboard.start.title')"
      :text="$t('dashboard.start.text')"
    />
    <DashboardGuide
      :devices="summary!.total"
      :with-capability="summary!.total - summary!.withoutCapability"
      :offerings="serviceOfferingsStore.serviceOfferings.length"
      :services="services.length"
      @skip="skipGuide"
    />
  </template>

  <template v-else>
    <base-page-header
      :title="$t('dashboard.title')"
      :text="overview"
    >
      <v-btn
        color="primary"
        prepend-icon="mdi-plus"
        to="/resources/instances?add=1"
      >
        {{ $t('dashboard.addDevice') }}
      </v-btn>
    </base-page-header>

    <div class="slm-kpis">
      <v-card
        v-for="kpi in kpis"
        :key="kpi.title"
        class="slm-kpi slm-lift"
        :to="kpi.to"
      >
        <span class="text-muted">{{ kpi.title }}</span>
        <strong>{{ kpi.value === undefined ? '–' : $n(kpi.value) }}</strong>
        <small class="text-muted">{{ kpi.text }}</small>
      </v-card>
    </div>

    <div class="slm-two">
      <v-card>
        <header class="slm-card__heading">
          <h2>{{ $t('dashboard.attention') }}</h2>
        </header>
        <v-list
          v-if="attention.length"
          lines="two"
        >
          <v-list-item
            v-for="item in attention"
            :key="item.key"
            :to="item.to"
            :title="item.title"
            :subtitle="item.text"
          >
            <template #prepend>
              <v-icon
                :icon="item.icon"
                :color="item.color"
              />
            </template>
          </v-list-item>
        </v-list>
        <p
          v-else
          class="pa-5 text-muted"
        >
          {{ $t('dashboard.nothing') }}
        </p>
      </v-card>

      <div class="slm-dashboard-side">
        <JobsChart
          v-if="!jobsUnknown"
          :days="jobsPerDay(jobsStore.jobs, 7)"
        />
        <v-card>
          <header class="slm-card__heading">
            <h2>{{ $t('dashboard.recent') }}</h2>
            <v-spacer />
            <v-btn to="/jobs">
              {{ $t('dashboard.allJobs') }}
            </v-btn>
          </header>
          <v-list
            v-if="jobsStore.jobs.length"
            id="jobsDashboardTable"
            lines="two"
          >
            <v-list-item
              v-for="job in jobsStore.jobs.slice(0, 5)"
              :key="job.id"
              :to="`/jobs/${job.id}`"
              :title="jobTitle(job)"
              :subtitle="deviceNames(job).join(', ')"
            >
              <template #append>
                <JobStatusChip :status="job.status" />
              </template>
            </v-list-item>
          </v-list>
          <p
            v-else
            class="pa-5 text-muted"
          >
            {{ jobsUnknown ? $t('jobs.loadFailed') : $t('dashboard.noJobs') }}
          </p>
        </v-card>
      </div>
    </div>
  </template>
</template>

<script setup lang="ts">
import {computed, ref, watch} from 'vue';
import {useI18n} from 'vue-i18n';
import {useDebounceFn} from '@vueuse/core';
import resourceQueryApi, {type DeviceSummary} from '@/api/resource-management/resourceQueryApi';
import ApiState from '@/api/apiState';
import logRequestError from '@/api/restApiHelper';
import type {ChangeRequest} from '@/api/service-management/client';
import ServiceManagementClient from '@/api/service-management/service-management-client';
import DashboardGuide from '@/components/dashboard/DashboardGuide.vue';
import JobsChart from '@/components/dashboard/JobsChart.vue';
import {failedToday, jobsPerDay} from '@/components/dashboard/dashboard';
import JobStatusChip from '@/components/jobs/JobStatusChip.vue';
import {useDiscoveryStore} from '@/stores/discoveryStore';
import {useJobsStore} from '@/stores/jobsStore';
import {useResourceClustersStore} from '@/stores/resourceClustersStore';
import {useResourceDevicesStore} from '@/stores/resourceDevicesStore';
import {useServiceInstancesStore} from '@/stores/serviceInstancesStore';
import {useServiceOfferingsStore} from '@/stores/serviceOfferingsStore';
import {jobCause} from '@/utils/jobSteps';
import {useJobNames} from '@/utils/useJobNames';

const GUIDE_KEY = 'slm.guideSkipped';
const MAX_PER_KIND = 3;

const {t, n} = useI18n();
const jobsStore = useJobsStore();
const discoveryStore = useDiscoveryStore();
const resourceClustersStore = useResourceClustersStore();
const resourceDevicesStore = useResourceDevicesStore();
const serviceInstancesStore = useServiceInstancesStore();
const serviceOfferingsStore = useServiceOfferingsStore();
const {jobTitle, deviceNames} = useJobNames();

const summary = ref<DeviceSummary>();
const changeRequests = ref<ChangeRequest[]>([]);
const changesUnknown = ref(false);
const ready = ref(false);
const guideSkipped = ref(localStorage.getItem(GUIDE_KEY) === 'true');

const services = computed(() => serviceInstancesStore.services);
// A failed request must not look like "none"
const jobsUnknown = computed(() => jobsStore.apiState === ApiState.ERROR && jobsStore.jobs.length === 0);
const servicesUnknown = computed(() => serviceInstancesStore.apiState === ApiState.ERROR && services.value.length === 0);
const overview = computed(() => jobsUnknown.value || changesUnknown.value ? undefined
  : t('dashboard.failedToday', {count: n(failed.value.length), changes: n(changeRequests.value.length)}));
const failed = computed(() => failedToday(jobsStore.jobs));
// Without the numbers of the devices it is not known whether the installation is new
const showGuide = computed(() => !guideSkipped.value && summary.value !== undefined && !servicesUnknown.value && services.value.length === 0
  && (summary.value.total === 0 || summary.value.withoutCapability === summary.value.total));

const loadSummary = async () => {
  try {
    summary.value = await resourceQueryApi.summary();
  } catch (e) {
    logRequestError(e);
  }
};
const loadChangeRequests = async () => {
  try {
    // Waiting for the decision of this user
    changeRequests.value = (await ServiceManagementClient.changeRequestsApi.getChangeRequests(undefined, undefined, true, false)).data ?? [];
    changesUnknown.value = false;
  } catch (e) {
    changesUnknown.value = true;
    logRequestError(e);
  }
};

Promise.all([
  loadSummary(),
  loadChangeRequests(),
  jobsStore.updateStore(),
  serviceInstancesStore.updateStore(),
  serviceOfferingsStore.updateStore(),
  resourceClustersStore.updateStore(),
  discoveryStore.getDiscoveredResources(),
]).finally(() => {
  ready.value = true;
});
watch(() => resourceDevicesStore.revision, useDebounceFn(loadSummary, 1000, {maxWait: 5000}));

const targets = computed(() => new Set(services.value.map(({resourceId}) => resourceId)).size);
const kpis = computed(() => [
  {title: t('shell.searchDevices'), value: summary.value?.total, text: t('dashboard.withUpdate', {count: n(summary.value?.updateAvailable ?? 0)}), to: '/resources/instances'},
  {title: t('dashboard.services'), value: servicesUnknown.value ? undefined : services.value.length, text: servicesUnknown.value ? t('services.loadFailed') : t('dashboard.onDevices', {count: n(targets.value)}, targets.value), to: '/services/instances'},
  {title: t('dashboard.changes'), value: changesUnknown.value ? undefined : changeRequests.value.length, text: t('dashboard.waiting'), to: '/change-requests'},
  {title: t('dashboard.failedJobs'), value: jobsUnknown.value ? undefined : failed.value.length, text: t('dashboard.today'), to: '/jobs'},
]);

const attention = computed(() => [
  ...failed.value.slice(0, MAX_PER_KIND).map(job => ({
    key: job.id!,
    icon: 'mdi-alert-circle-outline',
    color: 'error',
    title: t('dashboard.jobFailed', {name: jobTitle(job)}),
    text: [deviceNames(job).join(', '), t(`jobs.cause.${jobCause(job)}.title`)].filter(Boolean).join(' · '),
    to: `/jobs/${job.id}`,
  })),
  ...changeRequests.value.slice(0, MAX_PER_KIND).map(change => ({
    key: change.id!,
    icon: 'mdi-source-pull',
    color: 'warning',
    title: change.title ?? t('dashboard.changes'),
    text: t('dashboard.waiting'),
    to: `/change-requests/${change.id}`,
  })),
  ...[...(summary.value?.updates ?? [])].sort((a, b) => b.devices - a.devices).slice(0, MAX_PER_KIND).map(update => ({
    key: `${update.product}-${update.version}`,
    icon: 'mdi-arrow-up',
    color: 'secondary',
    title: t('dashboard.updateFor', {version: update.version, product: update.product}),
    text: t('dashboard.devices', {count: n(update.devices)}, update.devices),
    to: `/resources/instances?product=${encodeURIComponent(update.product)}&condition=UPDATE_AVAILABLE`,
  })),
  ...(summary.value?.withoutLocation ? [{
    key: 'location',
    icon: 'mdi-map-marker-off-outline',
    color: undefined,
    title: t('dashboard.withoutLocation', {count: n(summary.value.withoutLocation)}, summary.value.withoutLocation),
    text: t('dashboard.assignLocation'),
    to: '/resources/instances?condition=NO_LOCATION',
  }] : []),
  ...(discoveryStore.discoveredResources.length ? [{
    key: 'discovery',
    icon: 'mdi-radar',
    color: undefined,
    title: t('dashboard.found', {count: n(discoveryStore.discoveredResources.length)}, discoveryStore.discoveredResources.length),
    text: t('dashboard.inbox'),
    to: '/discovery/inbox',
  }] : []),
]);

function skipGuide() {
  guideSkipped.value = true;
  localStorage.setItem(GUIDE_KEY, 'true');
}
</script>

<style lang="scss">
.slm-kpi.v-card {
  display: grid;
  gap: 2px;
  padding: 18px 20px;

  strong { font-size: 30px; font-weight: 600; line-height: 1.15; letter-spacing: -0.02em; color: rgb(var(--v-theme-heading)); }
}

.slm-dashboard-side { display: grid; gap: var(--slm-gap); grid-template-columns: minmax(0, 1fr); }
</style>
