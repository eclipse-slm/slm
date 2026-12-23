<template>
  <div>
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
  </div>
</template>

<script setup lang="ts">
import {computed, ref, watch} from "vue";
import {useI18n} from "vue-i18n";
import {useToast} from "@/utils/toast";
import logRequestError from "@/api/restApiHelper";
import ServiceManagementClient from "@/api/service-management/service-management-client";
import type {ServiceInstanceHistoryEntry} from "@/api/service-management/client";
import ConfirmDialog from "@/components/base/ConfirmDialog.vue";
import DependencyWarnings from "@/components/services/DependencyWarnings.vue";
import OrderResult from "@/components/services/details/OrderResult.vue";
import {useGatedJobsStore} from "@/stores/gatedJobsStore";
import {errorMessage} from "@/utils/changeRequests";
import {formatDateTime} from "@/utils/dateUtils";
import {isWaitingForProductionWindow} from "@/utils/gatedJob";
import {versionChangeDependencyWarnings} from "@/utils/offeringDependencies";

/** Versions a service had, newest first, and the rollback to the previous one. */
const props = defineProps<{
  serviceInstanceId: string;
  /** Version the service has now: another one means that there is a new entry */
  versionId?: string | null;
}>();

const {t} = useI18n();
const $toast = useToast();
const api = ServiceManagementClient.serviceInstancesApi;

const history = ref<ServiceInstanceHistoryEntry[]>([]);
const rollbackDialog = ref(false);
const rollbackWarnings = ref<string[]>([]);

/** Version a rollback goes to; undefined if there is none. */
const previous = computed(() => history.value.find(entry => entry.rollbackTarget));

const historyHeaders = computed(() => [
  column('timestamp', 'time'), column('type', 'action'), column('version', 'version'), column('result', 'result'),
  column('verificationState', 'check'), column('reason', 'reason'),
]);

function column(key: string, text: string) {
  const title = t(`services.history.${text}`);
  return {title, key, sortable: false, cellProps: {'data-label': title}};
}

watch(() => props.serviceInstanceId, () => {
  history.value = [];
  rollbackDialog.value = false;
});
watch([() => props.serviceInstanceId, () => props.versionId], () => loadHistory(props.serviceInstanceId), {immediate: true});

function loadHistory(id: string) {
  api.getHistoryOfServiceInstance(id).then(response => {
    if (props.serviceInstanceId === id) {
      history.value = response.data ?? [];
    }
  }).catch(logRequestError);
}

function onRollbackClicked() {
  rollbackWarnings.value = [];
  rollbackDialog.value = true;
  const target = previous.value?.serviceOfferingVersionId;
  if (target) {
    versionChangeDependencyWarnings(api, props.serviceInstanceId, target).then(warnings => {
      rollbackWarnings.value = warnings;
    });
  }
}

function onRollbackConfirmed() {
  const id = props.serviceInstanceId;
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
