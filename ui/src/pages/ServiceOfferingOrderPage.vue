<template>
  <base-page-header
    :title="$t('catalog.order.title', {name: offering?.name ?? ''})"
    :text="offering?.shortDescription"
    :back="{title: offering?.name ?? $t('catalog.title'), to: `/services/offerings/${serviceOfferingId}`}"
  />

  <base-empty-state
    v-if="failed"
    icon="mdi-alert-circle-outline"
    :title="$t('catalog.loadFailed')"
    :text="$t('catalog.loadFailedText')"
  >
    <v-btn
      prepend-icon="mdi-refresh"
      @click="load"
    >
      {{ $t('catalog.retry') }}
    </v-btn>
  </base-empty-state>
  <progress-circular v-else-if="!version || !targets" />
  <base-empty-state
    v-else-if="targets.length === 0"
    icon="mdi-monitor-off"
    :title="$t('catalog.order.noTargets')"
    :text="$t('catalog.order.noTargetsText')"
  >
    <v-btn :to="`/services/offerings/${serviceOfferingId}`">
      {{ $t('catalog.order.showRequirements') }}
    </v-btn>
  </base-empty-state>

  <template v-else>
    <order-results
      v-if="showResults"
      :entries="bulk.entries.value"
      :running="bulk.running.value"
      :done="bulk.done.value"
      :stopped-by="bulk.stoppedBy.value"
      :retry-count="retryIds.length"
      :name-of="nameOf"
      @cancel="bulk.cancel"
      @retry="onRetry"
    />

    <!-- Stays mounted during an order for several devices: the values are needed for the next one -->
    <ValidationForm
      v-show="!showResults"
      v-slot="{ meta, handleSubmit, submitCount }"
      class="slm-two slm-order"
      @submit="() => {}"
    >
      <div class="slm-order__steps">
        <base-material-card :title="`1. ${$t('catalog.order.where')}`">
          <order-target-select
            v-model="selected"
            :targets="targets"
            :total="total"
          />
        </base-material-card>

        <base-material-card :title="`2. ${$t('catalog.order.settings')}`">
          <owner-group-select v-model="ownerGroup" />
          <section
            v-for="category in categories"
            :key="category.id"
          >
            <h3 v-if="categories.length > 1 || userStore.sharedUserGroups.length > 0">
              {{ category.name }}
            </h3>
            <service-option-value
              v-for="option in category.serviceOptions"
              :key="`${option.relation}|${option.key}`"
              :service-option="option"
              :label="option.name || option.key"
              :hint="option.description || undefined"
              @update:service-option="Object.assign(option, $event)"
            />
          </section>
          <p
            v-if="categories.length === 0"
            class="text-muted mb-0"
          >
            {{ $t('catalog.order.noSettings') }}
          </p>
          <v-textarea
            v-if="selected.length > 1"
            v-model="justification"
            class="mt-2"
            :label="$t('catalog.order.justification')"
            :hint="$t('catalog.order.justificationHint')"
            persistent-hint
            rows="2"
            auto-grow
          />
        </base-material-card>
      </div>

      <base-material-card
        :title="`3. ${$t('catalog.order.check')}`"
        class="slm-order__check"
      >
        <dl class="slm-facts mt-0">
          <dt>{{ $t('catalog.order.service') }}</dt>
          <dd>{{ offering?.name }} <span class="mono">{{ version.version }}</span></dd>
          <dt>{{ $t('catalog.order.devices') }}</dt>
          <dd>{{ selected.length === 1 ? nameOf(selected[0]) : $t('catalog.order.selected', {count: selected.length.toLocaleString(locale)}, selected.length) }}</dd>
        </dl>
        <v-alert
          v-if="tooMany"
          type="error"
          class="mt-4"
          :text="$t('catalog.order.tooMany', {max: MAX_BULK_DEVICES})"
        />
        <v-alert
          v-else-if="submitCount > 0 && !meta.valid"
          type="error"
          class="mt-4"
          :text="$t('catalog.validation.check')"
        />
        <p
          v-if="selected.length > 1 && !tooMany"
          class="text-muted mt-4 mb-0"
        >
          {{ $t('catalog.order.severalHint') }}
        </p>
        <div class="d-flex flex-column ga-2 mt-4">
          <base-blocked-hint
            v-if="selected.length === 0"
            show
            :text="$t('catalog.order.noDevice')"
          />
          <v-btn
            color="primary"
            size="large"
            prepend-icon="mdi-rocket-launch-outline"
            :loading="ordering"
            :disabled="selected.length === 0 || tooMany"
            @click="handleSubmit(order)"
          >
            {{ selected.length > 1 ? $t('catalog.order.deployTo', {count: selected.length.toLocaleString(locale)}) : $t('catalog.deploy') }}
          </v-btn>
          <v-btn
            size="large"
            @click="router.push('/services/offerings')"
          >
            {{ $t('buttons.Cancel') }}
          </v-btn>
        </div>
      </base-material-card>
    </ValidationForm>
  </template>

  <change-request-proposal-dialog
    :show="changeRequestProposal !== null"
    :draft="changeRequestProposal?.draft"
    :reason="changeRequestProposal?.reason"
    @canceled="changeRequestProposal = null"
    @submitted="changeRequestProposal = null"
  />
</template>

<script setup lang="ts">
import '@/design/catalog.scss';
import {computed, ref} from 'vue';
import {useI18n} from 'vue-i18n';
import {onBeforeRouteLeave, useRouter} from 'vue-router';
import {Form as ValidationForm} from 'vee-validate';
import resourceQueryApi from '@/api/resource-management/resourceQueryApi';
import logRequestError from '@/api/restApiHelper';
import type {ChangeRequestCreateRequest, ServiceOfferingVersionDTOApi} from '@/api/service-management/client';
import ServiceManagementClient from '@/api/service-management/service-management-client';
import ProgressCircular from '@/components/base/ProgressCircular.vue';
import ChangeRequestProposalDialog from '@/components/change_requests/ChangeRequestProposalDialog.vue';
import ServiceOptionValue from '@/components/service_offerings/ServiceOptionValue.vue';
import OrderResults from '@/components/service_offerings/order/OrderResults.vue';
import OrderTargetSelect from '@/components/service_offerings/order/OrderTargetSelect.vue';
import {optionValues, toTargets, type OrderTarget} from '@/components/service_offerings/order/orderTargets';
import OwnerGroupSelect from '@/components/user/OwnerGroupSelect.vue';
import {useDeviceNamesStore} from '@/stores/deviceNamesStore';
import {useResourceClustersStore} from '@/stores/resourceClustersStore';
import {useServiceOfferingsStore} from '@/stores/serviceOfferingsStore';
import {useUserStore} from '@/stores/userStore';
import {MAX_BULK_DEVICES, useBulkRun, type BulkResult} from '@/utils/bulkRun';
import {errorMessage, isChangeRequestRequired} from '@/utils/changeRequests';
import {isWaitingForProductionWindow} from '@/utils/gatedJob';
import AnsibleServiceClient from '@/api/ansible-service/ansible-service-client';
import {useToast} from '@/utils/toast';

const props = defineProps<{serviceOfferingId: string, serviceOfferingVersionId: string}>();

const {t, locale} = useI18n();
const router = useRouter();
const $toast = useToast();
const names = useDeviceNamesStore();
const clusters = useResourceClustersStore();
const offerings = useServiceOfferingsStore();
const userStore = useUserStore();

const version = ref<ServiceOfferingVersionDTOApi>();
const targets = ref<OrderTarget[]>();
const total = ref<number>();
const failed = ref(false);
const selected = ref<string[]>([]);
// undefined: the personal group (the instance belongs to the user)
const ownerGroup = ref<string>();
const justification = ref('');
const ordering = ref(false);
const showResults = ref(false);
/** Without an answer the order may have arrived: such devices are not offered for another try. */
const unanswered = new Set<string>();
// set when change control rejects the deployment: offers to submit it as a change request
const changeRequestProposal = ref<{reason: string | null, draft: ChangeRequestCreateRequest} | null>(null);

const offering = computed(() => offerings.serviceOfferingById(props.serviceOfferingId));
const categories = computed(() => (version.value?.serviceOptionCategories ?? []).filter(category => category.serviceOptions?.length));
const tooMany = computed(() => selected.value.length > MAX_BULK_DEVICES);
const bulk = useBulkRun(startOne);
const retryIds = computed(() => bulk.running.value ? [] : bulk.entries.value
  .filter(({id, state}) => state === 'not-started' || (state === 'failed' && !unanswered.has(id)))
  .map(entry => entry.id));

const nameOf = (id: string) => clusters.clusterById(id)?.name ?? names.nameOf(id) ?? id;

function sendOrder(resourceId: string) {
  return ServiceManagementClient.serviceOfferingVersionsApi.orderServiceOfferingVersionById(
    props.serviceOfferingId,
    props.serviceOfferingVersionId,
    {
      serviceOptionValues: optionValues(version.value!),
      deploymentCapabilityServiceId: capabilityOf(resourceId),
      // only a shared group is sent; without it the instance belongs to the user
      ownerGroup: ownerGroup.value && ownerGroup.value !== userStore.fullPathUserGroupId ? ownerGroup.value : undefined,
    },
  );
}

const capabilityOf = (resourceId: string) => targets.value!.find(target => target.id === resourceId)!.capabilityServiceId;

function changeRequestDraft(resourceId: string): ChangeRequestCreateRequest {
  return {
    action: 'DEPLOY',
    title: `Deploy ${version.value!.version ?? 'version'} on resource ${resourceId}`,
    serviceOfferingId: props.serviceOfferingId,
    toVersionId: props.serviceOfferingVersionId,
    targetResourceId: resourceId,
    deploymentCapabilityServiceId: capabilityOf(resourceId),
    serviceOptionValues: optionValues(version.value!),
  };
}

function order() {
  if (ordering.value || bulk.running.value) {
    return;
  }
  if (selected.value.length === 1) {
    orderSingle(selected.value[0]);
  } else {
    unanswered.clear();
    showResults.value = true;
    bulk.run([...selected.value]);
  }
}

/** Deploy jobs of a device, undefined if the jobs cannot be read. */
async function deployJobsOf(resourceId: string): Promise<string[] | undefined> {
  try {
    return ((await AnsibleServiceClient.jobsApi.getJobs()).data ?? [])
      .filter(job => job.correlation?.type === 'SERVICE_DEPLOY' && job.resourceIds?.includes(resourceId))
      .map(job => job.id!);
  } catch (error) {
    logRequestError(error);
    return undefined;
  }
}

/** The order does not name its job: it is the deploy job of the device that was not there before. */
async function startedJob(resourceId: string, before?: string[]): Promise<string | undefined> {
  for (let attempt = 0; before && attempt < 5; attempt++) {
    const jobId = (await deployJobsOf(resourceId))?.find(id => !before.includes(id));
    if (jobId) {
      return jobId;
    }
    await new Promise(resolve => setTimeout(resolve, 700));
  }
  return undefined;
}

async function orderSingle(resourceId: string) {
  ordering.value = true;
  try {
    const deployJobs = await deployJobsOf(resourceId);
    const response = await sendOrder(resourceId);
    if (isWaitingForProductionWindow(response)) {
      $toast.info(t('ProductionWindows.Notice.Waiting'));
      router.push('/services/instances');
      return;
    }
    const jobId = await startedJob(resourceId, deployJobs);
    $toast.info(t('catalog.order.started'));
    router.push(jobId ? `/jobs/${jobId}` : '/services/instances');
  } catch (error) {
    if (isChangeRequestRequired(error)) {
      changeRequestProposal.value = {reason: errorMessage(error), draft: changeRequestDraft(resourceId)};
      return;
    }
    $toast.error(errorMessage(error) ?? t('catalog.order.failed'));
    logRequestError(error);
  } finally {
    ordering.value = false;
  }
}

/** One order of several. Under change control it is submitted as change request if the user gave a justification. */
async function startOne(resourceId: string): Promise<BulkResult> {
  try {
    return isWaitingForProductionWindow(await sendOrder(resourceId)) ? 'waiting-window' : 'started';
  } catch (error) {
    if (!isChangeRequestRequired(error)) {
      const status = (error as {response?: {status?: number}}).response?.status;
      if (!status || status === 502 || status === 504) {
        unanswered.add(resourceId);
        throw new Error(t('catalog.order.noAnswer'), {cause: error});
      }
      throw error;
    }
    if (!justification.value.trim()) {
      throw new Error(t('catalog.order.needsJustification'), {cause: error});
    }
    await ServiceManagementClient.changeRequestsApi.createChangeRequest({
      ...changeRequestDraft(resourceId),
      description: justification.value.trim(),
      submit: true,
    });
    return 'waiting-approval';
  }
}

function onRetry() {
  selected.value = retryIds.value;
  showResults.value = false;
}

onBeforeRouteLeave(() => !bulk.running.value || window.confirm(t('catalog.order.leave')));

async function load() {
  failed.value = false;
  try {
    const api = ServiceManagementClient.serviceOfferingVersionsApi;
    const [versionResponse, matching] = await Promise.all([
      api.getServiceOfferingVersionById(props.serviceOfferingId, props.serviceOfferingVersionId),
      api.getResourcesMatchingServiceRequirements(props.serviceOfferingId, props.serviceOfferingVersionId),
    ]);
    version.value = versionResponse.data;
    targets.value = toTargets(matching.data);
    if (targets.value.length === 1) {
      selected.value = [targets.value[0].id];
    }
  } catch (e) {
    failed.value = true;
    logRequestError(e);
  }
}

load();
resourceQueryApi.query({size: 1}).then(page => {
  total.value = page.total + clusters.clusters.length;
}).catch(logRequestError);
if (offerings.serviceOfferings.length === 0) {
  offerings.getServiceOfferings();
}
if (offerings.serviceManagementSystemVariables.length === 0) {
  offerings.getVariables();
}
</script>

<style lang="scss">
.slm-order {
  h3 { margin: 4px 0 12px; font-size: 15px; font-weight: 600; color: rgb(var(--v-theme-heading)); }

  // Space between a hint and the label of the next field
  section .v-input { margin-bottom: 10px; }

  &__steps { min-width: 0; }
  &__check { position: sticky; top: 20px; }
}
</style>
