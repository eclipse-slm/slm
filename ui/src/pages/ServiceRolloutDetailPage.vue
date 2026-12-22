<script setup lang="ts">
import {computed, onMounted, onUnmounted, ref} from "vue";
import {useI18n} from "vue-i18n";
import ServiceManagementClient from "@/api/service-management/service-management-client";
import logRequestError from "@/api/restApiHelper";
import type {ServiceRollout} from "@/api/service-management/client";
import RolloutProgressBar from "@/components/service_rollouts/RolloutProgressBar.vue";
import RolloutStateChip from "@/components/service_rollouts/RolloutStateChip.vue";
import ServiceRolloutCancelDialog from "@/components/service_rollouts/ServiceRolloutCancelDialog.vue";
import ServiceRolloutTargetsTable from "@/components/service_rollouts/ServiceRolloutTargetsTable.vue";
import {isRolloutInProgress, rolloutProgress} from "@/components/service_rollouts/serviceRollouts";
import {useServiceRolloutActions} from "@/components/service_rollouts/useServiceRolloutActions";
import {offeringVersion} from "@/components/services/serviceInstances";
import {useServiceOfferingsStore} from "@/stores/serviceOfferingsStore";
import {formatDateTime} from "@/utils/dateUtils";

/** One rollout with its targets; refreshes while it is in progress. */
const props = defineProps<{ serviceRolloutId: string }>();

const {t} = useI18n();
const serviceOfferingsStore = useServiceOfferingsStore();

const rollout = ref<ServiceRollout | null>(null);
const notFound = ref(false);
const failed = ref(false);
/** Shown as numbers below the bar. */
const COUNTS = ['succeeded', 'failed', 'running', 'waiting', 'pending', 'skipped'] as const;
let timer: ReturnType<typeof setInterval> | undefined;

const {actions, toCancel, confirmCancel} = useServiceRolloutActions(updated => { rollout.value = updated; });
const progress = computed(() => rolloutProgress(rollout.value));
const offering = computed(() => serviceOfferingsStore.serviceOfferingById(rollout.value?.serviceOfferingId));
const targetVersion = computed(() => offeringVersion(offering.value, rollout.value?.targetServiceOfferingVersionId)?.version);
const buttons = computed(() => rollout.value ? actions(rollout.value).filter(action => !action.hidden) : []);

function load() {
  ServiceManagementClient.serviceRolloutsApi.getServiceRollout(props.serviceRolloutId).then(response => {
    rollout.value = response.data;
    failed.value = false;
  }).catch(e => {
    notFound.value = e?.response?.status === 404;
    failed.value = !notFound.value;
    logRequestError(e);
  });
}

onMounted(() => {
  serviceOfferingsStore.getServiceOfferings();
  load();
  timer = setInterval(() => {
    if (isRolloutInProgress(rollout.value)) {
      load();
    }
  }, 5000);
});
onUnmounted(() => clearInterval(timer));
</script>

<template>
  <base-page-header
    :title="offering?.name ?? t('ServiceRollouts.rollout')"
    :text="rollout ? [t(`ServiceRollouts.modes.${rollout.mode}`), targetVersion].filter(Boolean).join(' ') : undefined"
    :back="{title: t('ServiceRollouts.title'), to: '/services/rollouts'}"
  >
    <template #status>
      <RolloutStateChip
        v-if="rollout"
        :state="rollout.state"
      />
    </template>
    <v-btn
      v-for="action in buttons"
      :key="action.key"
      :prepend-icon="action.icon"
      :class="action.color ? `text-${action.color}` : undefined"
      @click="action.onClick"
    >
      {{ action.title }}
    </v-btn>
  </base-page-header>

  <v-alert
    v-if="notFound || failed"
    type="error"
  >
    {{ t(notFound ? 'ServiceRollouts.notFound' : 'rollouts.loadFailed') }}
  </v-alert>
  <v-progress-linear
    v-else-if="!rollout"
    indeterminate
  />

  <template v-if="rollout">
    <v-alert
      v-if="rollout.stateMessage"
      :type="rollout.state === 'FAILED' ? 'error' : rollout.state === 'PAUSED' ? 'warning' : 'info'"
    >
      {{ rollout.stateMessage }}
    </v-alert>
    <v-alert
      v-if="rollout.hiddenTargets"
      type="info"
    >
      {{ t('ServiceRollouts.hiddenTargets', {n: rollout.hiddenTargets}) }}
    </v-alert>

    <div class="slm-two">
      <base-material-card :title="t('ServiceRollouts.headers.progress')">
        <div class="pa-4">
          <RolloutProgressBar :rollout="rollout" />
          <dl class="rollout-counts">
            <div
              v-for="key in COUNTS"
              :key="key"
            >
              <dd>{{ progress[key] }}</dd>
              <dt>{{ t(`rollouts.count.${key}`) }}</dt>
            </div>
          </dl>
        </div>
      </base-material-card>

      <base-material-card :title="t('rollouts.settings')">
        <dl class="rollout-facts pa-4">
          <template v-if="rollout.changeRequestId">
            <dt>{{ t('ServiceRollouts.changeRequest') }}</dt>
            <dd>
              <router-link :to="`/change-requests/${rollout.changeRequestId}`">
                {{ t('ServiceRollouts.showChangeRequest') }}
              </router-link>
            </dd>
          </template>
          <dt>{{ t('ServiceRollouts.maxParallel') }}</dt>
          <dd>{{ rollout.maxParallel }}</dd>
          <dt>{{ t('ServiceRollouts.maxFailures') }}</dt>
          <dd>{{ rollout.maxFailures }}</dd>
          <template v-if="rollout.reason">
            <dt>{{ t('ServiceRollouts.reason') }}</dt>
            <dd>{{ rollout.reason }}</dd>
          </template>
          <dt>{{ t('ServiceRollouts.headers.created') }}</dt>
          <dd>{{ formatDateTime(rollout.created) }}</dd>
          <template v-if="rollout.finished">
            <dt>{{ t('ServiceRollouts.headers.finished') }}</dt>
            <dd>{{ formatDateTime(rollout.finished) }}</dd>
          </template>
        </dl>
      </base-material-card>
    </div>

    <base-material-card :title="t('rollouts.targets', {n: rollout.targets?.length ?? 0})">
      <div class="pa-4">
        <ServiceRolloutTargetsTable :targets="rollout.targets ?? []" />
      </div>
    </base-material-card>
  </template>

  <ServiceRolloutCancelDialog
    :rollout="toCancel"
    @canceled="toCancel = null"
    @confirmed="confirmCancel"
  />
</template>

<style scoped lang="scss">
.rollout-counts {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(96px, 1fr));
  gap: 12px;
  margin: 16px 0 0;

  dd { margin: 0; font-size: 22px; font-weight: 600; color: rgb(var(--v-theme-heading)); }
  dt { font-size: 13px; color: rgb(var(--v-theme-muted)); }
}

.rollout-facts {
  display: grid;
  grid-template-columns: max-content minmax(0, 1fr);
  gap: 8px 20px;
  margin: 0;

  dt { color: rgb(var(--v-theme-muted)); }
  dd { margin: 0; overflow-wrap: anywhere; }
}
</style>
