<template>
  <v-dialog
    :model-value="show"
    width="600"
    :persistent="running"
    @update:model-value="value => { if (!value) close() }"
  >
    <v-card class="pa-6">
      <h2>{{ $t('devices.bulk.capabilityTitle') }}</h2>

      <div
        v-if="entries.length === 0"
        class="slm-bulk-form"
      >
        <v-select
          v-model="capabilityId"
          :items="capabilities"
          item-title="name"
          item-value="id"
          :label="$t('devices.capability')"
          hide-details
        />
        <p v-if="capabilityId && targets">
          {{ $t('devices.bulk.capabilityTargets', {count: $n(targets.length), total: $n(resourceIds.length)}) }}
        </p>
        <v-alert
          v-if="targets && targets.length > MAX_BULK_DEVICES"
          type="warning"
        >
          {{ $t('devices.bulk.tooMany', {max: MAX_BULK_DEVICES}) }}
        </v-alert>
        <p class="text-muted">
          {{ $t('devices.bulk.capabilityHint') }}
        </p>
      </div>
      <BulkRunProgress
        v-else
        class="my-4"
        :entries="entries"
        :done="done"
        :stopped-by="stoppedBy"
      />

      <div class="slm-dialog-actions">
        <v-btn
          v-if="running"
          :disabled="stoppedBy !== undefined"
          @click="cancel"
        >
          {{ $t('devices.bulk.stop') }}
        </v-btn>
        <v-btn
          v-else
          @click="close"
        >
          {{ entries.length ? $t('devices.close') : $t('devices.cancel') }}
        </v-btn>
        <v-btn
          v-if="entries.length === 0"
          color="primary"
          :disabled="!targets?.length || targets.length > MAX_BULK_DEVICES"
          @click="start"
        >
          {{ $t('devices.bulk.install') }}
        </v-btn>
        <v-btn
          v-else-if="!running"
          color="primary"
          to="/jobs"
        >
          {{ $t('devices.bulk.showJobs') }}
        </v-btn>
      </div>
    </v-card>
  </v-dialog>
  <CapabilityParamsDialog
    :show="askParameters"
    :capability-id="capabilityId"
    @canceled="askParameters = false"
    @confirmed="parameters => { askParameters = false; install(parameters) }"
  />
</template>

<script setup lang="ts">
/** Installs one capability on the selected devices, one job per device, started one after the other. */
import {computed, ref, watch} from 'vue';
import {useI18n} from 'vue-i18n';
import ResourceManagementClient from '@/api/resource-management/resource-management-client';
import resourceQueryApi from '@/api/resource-management/resourceQueryApi';
import logRequestError from '@/api/restApiHelper';
import CapabilityParamsDialog from '@/components/resources/capabilities/CapabilityParamsDialog.vue';
import BulkRunProgress from '@/components/resources/list/BulkRunProgress.vue';
import {useCapabilitiesStore} from '@/stores/capabilitiesStore';
import {useGatedResourceJobsStore} from '@/stores/gatedResourceJobsStore';
import {useUserStore} from '@/stores/userStore';
import {MAX_BULK_DEVICES, useBulkRun} from '@/utils/bulkRun';
import {useCapabilityUtils} from '@/utils/capabilityUtils';
import {isWaitingForProductionWindow} from '@/utils/gatedJob';

const props = defineProps<{show: boolean, resourceIds: string[]}>();
const emit = defineEmits<{closed: [], done: []}>();

const {t} = useI18n();
const capabilitiesStore = useCapabilitiesStore();
const userStore = useUserStore();
const {isDefineCapabilityDialogRequired} = useCapabilityUtils();

const capabilities = computed(() => capabilitiesStore.availableDeviceCapabilities);
const capabilityId = ref<string>();
const targets = ref<string[]>();
const askParameters = ref(false);
let parameters: Record<string, string> = {};
let checkInstalled = false;

const {entries, running, stoppedBy, done, run, cancel} = useBulkRun(async id => {
  const compatibility = (await ResourceManagementClient.capabilityApi.getCapabilityCompatibilityOfResource(id)).data
    ?.find(entry => entry.capabilityId === capabilityId.value);
  if (compatibility && !compatibility.compatible) {
    throw new Error(compatibility.status === 'NOT_PROFILED' ? t('devices.notProfiled') : compatibility.message || t('devices.notCompatible'));
  }
  if (checkInstalled) {
    const {capabilityServiceIds} = (await ResourceManagementClient.resourcesApi.getResource(id)).data;
    if (capabilityServiceIds?.some(serviceId => capabilitiesStore.capabilityServiceById(serviceId)?.capabilityId === capabilityId.value)) {
      throw new Error(t('devices.bulk.alreadyInstalled'));
    }
  }
  const response = await ResourceManagementClient.capabilityApi.installCapabilityOnDevice(
    id, capabilityId.value!, userStore.fullPathUserGroupId, parameters, false);
  return isWaitingForProductionWindow(response) ? 'waiting-window' : 'started';
});

watch(() => props.show, show => {
  if (show) {
    entries.value = [];
    capabilityId.value = undefined;
    targets.value = undefined;
  }
});

// Devices that already have the capability are left out
watch(capabilityId, async id => {
  targets.value = undefined;
  if (id) {
    try {
      const {ids, truncated} = await resourceQueryApi.ids({capabilityId: id});
      const installed = new Set(ids);
      if (capabilityId.value === id) {
        // Not all devices that have it are known then, see the start
        checkInstalled = truncated;
        targets.value = props.resourceIds.filter(resourceId => !installed.has(resourceId));
      }
    } catch (e) {
      logRequestError(e);
    }
  }
});

function start() {
  if (isDefineCapabilityDialogRequired(capabilityId.value, false)) {
    askParameters.value = true;
  } else {
    install({});
  }
}

async function install(values: Record<string, string>) {
  parameters = values;
  await run(targets.value ?? []);
  void useGatedResourceJobsStore().getWaitingJobs();
}

function close() {
  if (!running.value) {
    if (entries.value.length) {
      emit('done');
    }
    emit('closed');
  }
}
</script>

<style lang="scss">
.slm-bulk-form { display: grid; gap: 14px; margin: 16px 0; }
.slm-dialog-actions { display: flex; flex-wrap: wrap; gap: 8px; justify-content: flex-end; margin-top: 8px; }
</style>
