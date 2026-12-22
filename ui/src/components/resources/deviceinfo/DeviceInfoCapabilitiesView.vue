<script setup lang="ts">

import {useGatedResourceJobsStore} from "@/stores/gatedResourceJobsStore";
import ResourceManagementClient from "@/api/resource-management/resource-management-client";
import {computed, onMounted, ref} from "vue";
import {useI18n} from "vue-i18n";
import ProgressCircular from "@/components/base/ProgressCircular.vue";
import {formatDateTime} from "@/utils/dateUtils";
import {useToast} from "@/utils/toast";
import {storeToRefs} from "pinia";
import {useResourceDevicesStore} from "@/stores/resourceDevicesStore";
import VCodeBlock from '@wdns/vue-code-block';
import {CapabilityJobDTO} from "@/api/resource-management/client";
import {useCapabilitiesStore} from "@/stores/capabilitiesStore";
import logRequestError from "@/api/restApiHelper";
import ConfirmDialog from "@/components/base/ConfirmDialog.vue";

const $toast = useToast();

const props = defineProps({
  resourceId: {
    type: String,
    required: true,
  },
});

const resourceDevicesStore = useResourceDevicesStore();
const capabilitiesStore = useCapabilitiesStore();
const {resourceById} = storeToRefs(resourceDevicesStore)
const {capabilityById, capabilityServiceById} = storeToRefs(capabilitiesStore)

const loading = ref(false);
const capabilityJobs = ref<CapabilityJobDTO[]>([])
const showConfirmCapabilityDeleteDialog = ref(false);
const capabilityServiceIdToDelete = ref<string>("");

onMounted(() => {
  loading.value = true;

  ResourceManagementClient.capabilityApi.getCapabilityJobsOfResource(props.resourceId).then((response) => {
    capabilityJobs.value = response.data
  }).catch(e => {
    logRequestError(e)
    console.error("Error loading capability jobs:", e)
  }).finally(() => {
    loading.value = false;
  })
});

const {t} = useI18n();
const jobTableHeaders = computed(() => [
  { title: t('devices.capabilityTab.name'), key: 'capability' },
  { title: t('devices.capabilityTab.state'), key: 'state' },
  { title: t('devices.capabilityTab.created'), key: 'createdAt' },
]);

const installed = computed(() => (resourceById.value(props.resourceId)?.capabilityServiceIds ?? []).map(id => ({
  id,
  service: capabilityServiceById.value(id),
  capability: capabilityById.value(capabilityServiceById.value(id)?.capabilityId),
})));
const STATES: Record<string, {tone: 'success' | 'info' | 'warning' | 'error', icon?: string}> = {
  READY: {tone: 'success'},
  INSTALL: {tone: 'info', icon: 'mdi-progress-download'},
  UNINSTALL: {tone: 'warning'},
  FAILED: {tone: 'error'},
};
const nameToDelete = computed(() => capabilityById.value(capabilityServiceById.value(capabilityServiceIdToDelete.value)?.capabilityId)?.name);

const logCollapsedStates = ref<Record<string, boolean>>({});
function toggleLogCollapse(firmwareUpdateJobId: string) {
  logCollapsedStates.value[firmwareUpdateJobId] = !logCollapsedStates.value[firmwareUpdateJobId];
}
const capabilityJobLogMessages = computed(() => (capabilityJobId: string) => {
  const job = capabilityJobs.value?.find(j => j.id === capabilityJobId);
  if (job?.logMessages?.length) {
    return job.logMessages.join('\n');
  }
  return "No messages available";
});

const onCapabilityDeletedConfirmed = () => {
  showConfirmCapabilityDeleteDialog.value = false;
  ResourceManagementClient.capabilityApi.removeCapabilityFromDevice(props.resourceId, capabilityServiceById.value(capabilityServiceIdToDelete.value)?.capabilityId ?? "")
    .then((response) => {
      if (useGatedResourceJobsStore().noticeIfWaiting(response)) {
        return;
      }
      $toast.info(`Capability '${capabilityById.value(capabilityServiceById.value(capabilityServiceIdToDelete.value)?.capabilityId)?.name}' removal initiated`);
    })
    .catch((e) => {
      logRequestError(e);
      $toast.error(`Failed to remove capability '${capabilityById.value(capabilityServiceById.value(capabilityServiceIdToDelete.value)?.capabilityId ?? "")?.name}'`);
    });
  capabilityServiceIdToDelete.value = ""
};

</script>

<template>
  <div>
    <div v-if="loading">
      <progress-circular />
    </div>

    <div v-else>
      <h2 class="text-headline-small mb-2">
        {{ $t('devices.capabilityTab.installed') }}
      </h2>
      <p
        v-if="installed.length === 0"
        class="text-muted"
      >
        {{ $t('devices.capabilityTab.none') }}
      </p>
      <v-list v-else>
        <v-list-item
          v-for="{id, service, capability} in installed"
          :key="id"
          :prepend-icon="capability?.logo ?? 'mdi-puzzle-outline'"
          :title="capability?.name ?? id"
        >
          <template #append>
            <base-status-chip
              v-if="service?.status"
              v-bind="STATES[service.status] ?? {}"
              :text="$t(`devices.capabilityState.${service.status}`)"
            />
            <v-btn
              icon="mdi-delete-outline"
              variant="text"
              color="error"
              size="small"
              class="ml-2"
              :aria-label="$t('devices.capabilityTab.remove', {name: capability?.name})"
              @click="showConfirmCapabilityDeleteDialog = true; capabilityServiceIdToDelete = id"
            />
          </template>
        </v-list-item>
      </v-list>
      <confirm-dialog
        :show="showConfirmCapabilityDeleteDialog"
        :title="$t('devices.capabilityTab.removeTitle')"
        :text="$t('devices.capabilityTab.removeText', {name: nameToDelete})"
        :confirm-button-label="$t('devices.capabilityTab.removeConfirm')"
        :cancel-button-label="$t('devices.cancel')"
        @canceled="showConfirmCapabilityDeleteDialog = false"
        @confirmed="onCapabilityDeletedConfirmed"
      />

      <h2 class="text-headline-small mt-6 mb-2">
        {{ $t('devices.capabilityTab.jobs') }}
      </h2>
      <p
        v-if="capabilityJobs.length === 0"
        class="text-muted"
      >
        {{ $t('devices.capabilityTab.noJobs') }}
      </p>
      <v-data-table
        v-else
        :headers="jobTableHeaders"
        :items="capabilityJobs"
        item-key="id"
        :sort-by="[{ key: 'createdAt', order: 'desc' }]"
        show-expand
      >
        <template #item.state="{ item }">
          <span>{{ item.state }}</span>
        </template>
        <template #item.capability="{ item }">
          <span>{{ capabilityById(item.capabilityId)?.name ?? item.capabilityId }}</span>
        </template>
        <template #item.createdAt="{ item }">
          <span>{{ formatDateTime(item.createdAt) }}</span>
        </template>
        <template #expanded-row="{ item }">
          <td
            class="ma-4"
            :colspan="jobTableHeaders.length+1"
          >
            <div
              v-if="item.stateTransitions?.length > 0"
              class="mx-4"
            >
              <v-timeline direction="horizontal">
                <v-timeline-item
                  v-for="transition in item.stateTransitions"
                  :key="transition.id"
                  dot-color="primary"
                >
                  <div>
                    <strong>{{ transition.toState }}</strong>
                    <div>{{ formatDateTime(transition.timestamp) }}</div>
                  </div>
                </v-timeline-item>
              </v-timeline>

              <v-row class="align-center mb-2">
                <span class="mr-2">Log</span>
                <v-icon
                  style="cursor: pointer;"
                  size="small"
                  @click="toggleLogCollapse(item.id)"
                >
                  {{ !logCollapsedStates[item.id] ? 'mdi-chevron-down' : 'mdi-chevron-up' }}
                </v-icon>
              </v-row>
              <v-expand-transition>
                <div v-show="logCollapsedStates[item.id]">
                  <VCodeBlock
                    :code="capabilityJobLogMessages(item.id)"
                    prismjs
                    lang="html"
                    theme="coy"
                  />
                </div>
              </v-expand-transition>
            </div>
            <div v-else>
              No state transitions
            </div>
          </td>
        </template>
      </v-data-table>
    </div>
  </div>
</template>
