<template>
  <v-dialog
    :model-value="serviceInstance !== null"
    max-width="1080"
    :fullscreen="mobile"
    scrollable
    @update:model-value="value => { if (!value) emit('closed') }"
  >
    <v-card
      v-if="serviceInstance"
      class="service-details"
    >
      <header class="service-details__head">
        <div>
          <h2>{{ offering?.name ?? serviceInstance.metaData?.service_name ?? serviceInstance.id }}</h2>
          <span class="text-muted">{{ version }}</span>
        </div>
        <v-btn
          icon="mdi-close"
          variant="text"
          :aria-label="t('services.close')"
          @click="emit('closed')"
        />
      </header>

      <v-tabs
        v-model="tab"
        class="flex-shrink-0"
        show-arrows
      >
        <v-tab
          v-for="name in tabs"
          :key="name"
          :value="name"
        >
          {{ t(`services.tab.${name}`) }}
        </v-tab>
      </v-tabs>

      <v-card-text>
        <v-alert
          v-if="failed"
          type="error"
          class="mb-4"
        >
          {{ t('services.detailsFailed') }}
        </v-alert>
        <v-progress-linear
          v-if="loading"
          indeterminate
        />

        <v-window
          v-model="tab"
          :touch="false"
        >
          <v-window-item value="overview">
            <dl class="service-facts">
              <dt>{{ t('services.id') }}</dt>
              <dd class="mono">
                {{ serviceInstance.id }}
              </dd>
              <dt>{{ t('services.offering') }}</dt>
              <dd>
                <router-link
                  v-if="offering"
                  :to="`/services/offerings/${offering.id}`"
                >
                  {{ offering.name }}
                </router-link>
                <template v-else>
                  –
                </template>
              </dd>
              <dt>{{ t('services.version') }}</dt>
              <dd>{{ version || '–' }}</dd>
              <dt>{{ t('services.column.target') }}</dt>
              <dd><TargetLabel :resource-id="serviceInstance.resourceId" /></dd>
              <dt>{{ t('services.column.ports') }}</dt>
              <dd><ServicePortLinks :instance="serviceInstance" /></dd>
              <template v-if="(serviceInstance.tags ?? []).length > 0">
                <dt>{{ t('services.column.tags') }}</dt>
                <dd>
                  <v-chip
                    v-for="tag in serviceInstance.tags"
                    :key="tag"
                    class="mr-1"
                  >
                    {{ tag }}
                  </v-chip>
                </dd>
              </template>
              <template v-if="(serviceInstance.groupIds ?? []).length > 0">
                <dt>{{ t('services.groups') }}</dt>
                <dd>
                  <v-chip
                    v-for="groupId in serviceInstance.groupIds"
                    :key="groupId"
                    class="mr-1"
                  >
                    {{ instancesStore.serviceInstanceGroupById(groupId)?.name ?? groupId }}
                  </v-chip>
                </dd>
              </template>
              <template v-if="details">
                <dt>{{ t('services.created') }}</dt>
                <dd>{{ formatDateTime(details.initialCreation) }}</dd>
                <dt>{{ t('services.changed') }}</dt>
                <dd>{{ formatDateTime(details.lastUpdate) }}</dd>
              </template>
            </dl>
          </v-window-item>

          <v-window-item value="options">
            <v-table
              v-if="options.length > 0"
              class="slm-stack"
            >
              <thead>
                <tr>
                  <th>{{ t('services.optionName') }}</th>
                  <th>{{ t('services.optionValue') }}</th>
                </tr>
              </thead>
              <tbody>
                <tr
                  v-for="option in options"
                  :key="optionKey(option)"
                >
                  <td>
                    {{ option.name }}
                    <div
                      v-if="option.description"
                      class="text-muted"
                    >
                      {{ option.description }}
                    </div>
                  </td>
                  <td class="service-details__value">
                    <span v-if="option.valueType === 'PASSWORD'">•••••••••••••</span>
                    <template v-else-if="option.valueType === 'AAS_SM_TEMPLATE'">
                      <a
                        v-if="aasLinks[optionKey(option)]"
                        :href="aasLinks[optionKey(option)].url"
                        target="_blank"
                        rel="noreferrer noopener"
                      >
                        {{ aasLinks[optionKey(option)].name }}
                        <v-icon
                          icon="mdi-open-in-new"
                          size="small"
                        />
                      </a>
                      <span v-else>{{ option.currentValue }}</span>
                    </template>
                    <a
                      v-else-if="isLink(String(option.currentValue ?? ''))"
                      :href="String(option.currentValue)"
                      target="_blank"
                      rel="noreferrer noopener"
                    >{{ option.currentValue }}</a>
                    <span v-else>{{ option.currentValue }}</span>
                  </td>
                </tr>
              </tbody>
            </v-table>
            <p
              v-else-if="!loading"
              class="text-muted"
            >
              {{ t('services.noOptions') }}
            </p>
          </v-window-item>

          <v-window-item value="access">
            <ServiceInstanceAccess :service-instance-id="serviceInstance.id!" />
          </v-window-item>

          <v-window-item value="versions">
            <div class="d-flex justify-end mb-2">
              <v-btn
                prepend-icon="mdi-undo"
                :disabled="!previous"
                @click="onRollbackClicked"
              >
                {{ t('services.rollback.action') }}
              </v-btn>
            </div>
            <v-data-table
              class="slm-stack"
              :headers="historyHeaders"
              :items="history"
              item-value="orderId"
              :hide-default-footer="history.length <= 10"
              :no-data-text="t('services.noEntries')"
            >
              <template #item.timestamp="{ item }">
                {{ formatDateTime(item.timestamp) }}
              </template>
              <template #item.type="{ item }">
                {{ item.type ? t(`services.orderType.${item.type}`) : '–' }}
              </template>
              <template #item.version="{ item }">
                {{ item.version ?? '–' }}
                <base-status-chip
                  v-if="item.current"
                  tone="success"
                  :text="t('services.current')"
                />
              </template>
              <template #item.result="{ item }">
                <OrderResult :result="item.result" />
              </template>
              <template #item.verificationState="{ item }">
                {{ item.verificationState ? t(`services.check.${item.verificationState}`) : '–' }}
              </template>
            </v-data-table>
          </v-window-item>

          <!-- Independent of the details, e.g. of a device that is gone: the log matters most then -->
          <v-window-item value="changeLog">
            <ServiceInstanceChangeLog :service-instance-id="serviceInstance.id!" />
          </v-window-item>

          <v-window-item value="orders">
            <v-data-table
              class="slm-stack"
              :headers="orderHeaders"
              :items="details?.orderHistory ?? []"
              item-value="id"
              :hide-default-footer="(details?.orderHistory ?? []).length <= 10"
              :no-data-text="t('services.noEntries')"
            >
              <template #item.created="{ item }">
                {{ formatDateTime(item.created) }}
              </template>
              <template #item.id="{ item }">
                <span class="mono">{{ item.id }}</span>
              </template>
              <template #item.serviceOrderResult="{ item }">
                <OrderResult :result="item.serviceOrderResult" />
              </template>
            </v-data-table>
          </v-window-item>
        </v-window>
      </v-card-text>

      <ConfirmDialog
        :show="rollbackDialog"
        :title="t('services.rollback.title')"
        :confirm-button-label="t('services.rollback.confirm')"
        :cancel-button-label="t('services.cancel')"
        width="480"
        @canceled="rollbackDialog = false"
        @confirmed="onRollbackConfirmed"
      >
        <template #content>
          {{ t('services.rollback.text', {version: previous?.version ?? ''}) }}
          <DependencyWarnings :warnings="rollbackWarnings" />
        </template>
      </ConfirmDialog>
    </v-card>
  </v-dialog>
</template>

<script setup lang="ts">
import {computed, ref, watch} from "vue";
import {useI18n} from "vue-i18n";
import {useBreakpoints} from "@/app/useBreakpoints";
import {useToast} from "@/utils/toast";
import logRequestError from "@/api/restApiHelper";
import ResourceManagementClient from "@/api/resource-management/resource-management-client";
import ServiceManagementClient from "@/api/service-management/service-management-client";
import type {
  ServiceInstance,
  ServiceInstanceDetails,
  ServiceInstanceHistoryEntry,
  ServiceOptionWithCurrentValue,
} from "@/api/service-management/client";
import ConfirmDialog from "@/components/base/ConfirmDialog.vue";
import DependencyWarnings from "@/components/services/DependencyWarnings.vue";
import ServicePortLinks from "@/components/services/ServicePortLinks.vue";
import TargetLabel from "@/components/services/TargetLabel.vue";
import OrderResult from "@/components/services/dialog/OrderResult.vue";
import ServiceInstanceAccess from "@/components/services/dialog/ServiceInstanceAccess.vue";
import ServiceInstanceChangeLog from "@/components/services/dialog/ServiceInstanceChangeLog.vue";
import {offeringVersion} from "@/components/services/serviceInstances";
import {useEnvStore} from "@/stores/environmentStore";
import {useGatedJobsStore} from "@/stores/gatedJobsStore";
import {useServiceInstancesStore} from "@/stores/serviceInstancesStore";
import {useServiceOfferingsStore} from "@/stores/serviceOfferingsStore";
import {encodeAasId} from "@/utils/aasId";
import {errorMessage, isLink} from "@/utils/changeRequests";
import {formatDateTime} from "@/utils/dateUtils";
import {isWaitingForProductionWindow} from "@/utils/gatedJob";
import {versionChangeDependencyWarnings} from "@/utils/offeringDependencies";

const props = withDefaults(defineProps<{ serviceInstance?: ServiceInstance | null }>(), {serviceInstance: null});
const emit = defineEmits<{ (e: 'closed'): void }>();

const {t} = useI18n();
const $toast = useToast();
const {mobile} = useBreakpoints();
const envStore = useEnvStore();
const instancesStore = useServiceInstancesStore();
const offeringsStore = useServiceOfferingsStore();
const api = ServiceManagementClient.serviceInstancesApi;

const tabs = ['overview', 'options', 'access', 'versions', 'changeLog', 'orders'];
const tab = ref('overview');
const details = ref<ServiceInstanceDetails | null>(null);
const history = ref<ServiceInstanceHistoryEntry[]>([]);
const aasLinks = ref<Record<string, { name: string, url: string }>>({});
const loading = ref(false);
const failed = ref(false);
const rollbackDialog = ref(false);
const rollbackWarnings = ref<string[]>([]);

const offering = computed(() => offeringsStore.serviceOfferingById(props.serviceInstance?.serviceOfferingId));
const version = computed(() => offeringVersion(offering.value, props.serviceInstance?.serviceOfferingVersionId)?.version ?? '');
const options = computed(() => details.value?.serviceOptions ?? []);
/** Version a rollback goes to; undefined if there is none. */
const previous = computed(() => history.value.find(entry => entry.rollbackTarget));

const historyHeaders = computed(() => [
  column('timestamp', 'time'), column('type', 'action'), column('version', 'version'), column('result', 'result'),
  column('verificationState', 'check'), column('reason', 'reason'),
]);
const orderHeaders = computed(() => [
  column('created', 'time'), column('id', 'order'), column('serviceOrderResult', 'result'),
]);

function column(key: string, text: string) {
  const title = t(`services.history.${text}`);
  return {title, key, sortable: false, cellProps: {'data-label': title}};
}

const optionKey = (option: ServiceOptionWithCurrentValue) => `${option.relation}|${option.key}`;

watch(() => props.serviceInstance?.id, id => {
  details.value = null;
  history.value = [];
  aasLinks.value = {};
  failed.value = false;
  tab.value = 'overview';
  rollbackDialog.value = false;
  if (id) {
    load(id);
    loadHistory(id);
  }
}, {immediate: true});

/** False if another service was opened in the meantime. */
const isCurrent = (id: string) => props.serviceInstance?.id === id;

async function load(id: string) {
  loading.value = true;
  try {
    const response = await api.getServiceInstanceDetails(id);
    if (isCurrent(id)) {
      details.value = response.data;
      options.value.filter(option => option.valueType === 'AAS_SM_TEMPLATE').forEach(option => loadAasLink(option));
    }
  } catch (e) {
    logRequestError(e);
    failed.value = isCurrent(id);
  } finally {
    if (isCurrent(id)) {
      loading.value = false;
    }
  }
}

async function loadAasLink(option: ServiceOptionWithCurrentValue) {
  try {
    const [submodel] = (await ResourceManagementClient.submodelTemplatesRestControllerApi
      .getSubmodelTemplateInstancesBySemanticId(encodeAasId(option.defaultValue), String(option.currentValue))).data;
    if (submodel?.smEndpoint) {
      aasLinks.value[optionKey(option)] = {
        name: submodel.name ?? String(option.currentValue),
        url: `${envStore.basyxAasGuiUrl}/?aas=${submodel.smEndpoint.replace('aas/submodels', 'aas&path=submodels')}`,
      };
    }
  } catch (e) {
    logRequestError(e);
  }
}

function loadHistory(id: string) {
  api.getHistoryOfServiceInstance(id).then(response => {
    if (isCurrent(id)) {
      history.value = response.data ?? [];
    }
  }).catch(logRequestError);
}

function onRollbackClicked() {
  rollbackWarnings.value = [];
  rollbackDialog.value = true;
  const target = previous.value?.serviceOfferingVersionId;
  if (target) {
    versionChangeDependencyWarnings(api, props.serviceInstance!.id!, target).then(warnings => {
      rollbackWarnings.value = warnings;
    });
  }
}

function onRollbackConfirmed() {
  const id = props.serviceInstance!.id!;
  rollbackDialog.value = false;
  api.rollbackServiceInstance(id, previous.value?.serviceOfferingVersionId ?? undefined, 'Manual rollback from UI').then(response => {
    if (isWaitingForProductionWindow(response)) {
      $toast.info(t('ProductionWindows.Notice.Waiting'));
      useGatedJobsStore().getWaitingJobs();
    } else {
      $toast.info(t('services.rollback.started'));
    }
    loadHistory(id);
  }).catch(e => {
    logRequestError(e);
    $toast.error(errorMessage(e) ?? t('services.rollback.failed'));
  });
}
</script>

<style lang="scss">
.service-details {
  &__head {
    display: flex;
    gap: 12px;
    align-items: flex-start;
    justify-content: space-between;
    padding: 18px 12px 8px 24px;

    h2 { margin: 0; font-size: 20px; font-weight: 600; color: rgb(var(--v-theme-heading)); overflow-wrap: anywhere; }
  }

  &__value { overflow-wrap: anywhere; }
}

.service-facts {
  display: grid;
  grid-template-columns: minmax(90px, max-content) minmax(0, 1fr);
  gap: 10px 24px;
  margin: 0;

  dt { color: rgb(var(--v-theme-muted)); }
  dd { margin: 0; overflow-wrap: anywhere; }
}
</style>
