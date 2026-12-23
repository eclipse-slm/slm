<template>
  <base-material-card
    :title="$t('BillOfMaterials.Title')"
    :text="$t(versionId ? 'BillOfMaterials.ManageText' : 'BillOfMaterials.CreateText')"
  >
    <template #after-heading>
      <v-btn
        v-if="stored"
        color="error"
        variant="text"
        prepend-icon="mdi-delete-outline"
        :loading="busy"
        @click="confirmRemove = true"
      >
        {{ $t('BillOfMaterials.Remove') }}
      </v-btn>
    </template>

    <div class="d-flex flex-wrap align-center ga-3">
      <v-file-input
        v-model="file"
        accept=".json,application/json,application/vnd.cyclonedx+json"
        prepend-icon=""
        prepend-inner-icon="mdi-paperclip"
        :label="$t('BillOfMaterials.File')"
        class="slm-bom-file"
        hide-details
      />
      <v-btn
        v-if="versionId"
        prepend-icon="mdi-upload"
        :color="file ? 'primary' : undefined"
        :disabled="!file"
        :loading="busy"
        @click="upload"
      >
        {{ $t(stored ? 'BillOfMaterials.Replace' : 'BillOfMaterials.Upload') }}
      </v-btn>
    </div>
    <p
      v-if="versionId"
      class="text-muted mt-3 mb-0"
    >
      {{ $t(stored ? 'BillOfMaterials.Stored' : 'BillOfMaterials.None') }}
    </p>

    <confirm-dialog
      :show="confirmRemove"
      :title="$t('BillOfMaterials.RemoveTitle')"
      :text="$t('BillOfMaterials.RemoveText')"
      :confirm-button-label="$t('BillOfMaterials.Remove')"
      @canceled="confirmRemove = false"
      @confirmed="remove"
    />
  </base-material-card>
</template>

<script setup lang="ts">
/**
 * Bill of materials of a version for those who may change the offering. For a stored version it is uploaded, replaced
 * and removed at once; for a new one the file is only chosen here (model "file") and sent when the version is created.
 */
import {ref, watch} from 'vue';
import {useI18n} from 'vue-i18n';
import logRequestError from '@/api/restApiHelper';
import ServiceManagementClient from '@/api/service-management/service-management-client';
import ConfirmDialog from '@/components/base/ConfirmDialog.vue';
import {errorMessage} from '@/utils/changeRequests';
import {useToast} from '@/utils/toast';

const props = defineProps<{offeringId: string, versionId?: string | null}>();
const file = defineModel<File | null>('file', {default: null});

const {t} = useI18n();
const $toast = useToast();
const api = ServiceManagementClient.serviceOfferingVersionsApi;
const stored = ref(false);
const busy = ref(false);
const confirmRemove = ref(false);

watch(() => props.versionId, async versionId => {
  stored.value = false;
  if (!versionId) return;
  try {
    stored.value = !!(await api.getServiceOfferingVersionById(props.offeringId, versionId)).data.hasBillOfMaterials;
  } catch (e) {
    logRequestError(e);
  }
}, {immediate: true});

async function run(call: () => Promise<unknown>, done: string, failed: string) {
  busy.value = true;
  try {
    await call();
    $toast.info(t(done));
    return true;
  } catch (e) {
    // e.g. 409: the version is in use, 400: not a CycloneDX document
    $toast.error([t(failed), errorMessage(e)].filter(Boolean).join(': '));
    logRequestError(e);
    return false;
  } finally {
    busy.value = false;
  }
}

async function upload() {
  const content = await file.value!.text();
  if (await run(() => api.setServiceOfferingVersionBillOfMaterials(props.offeringId, props.versionId!, content),
    'BillOfMaterials.Uploaded', 'BillOfMaterials.UploadFailed')) {
    stored.value = true;
    file.value = null;
  }
}

async function remove() {
  confirmRemove.value = false;
  if (await run(() => api.deleteServiceOfferingVersionBillOfMaterials(props.offeringId, props.versionId!),
    'BillOfMaterials.Removed', 'BillOfMaterials.RemoveFailed')) {
    stored.value = false;
  }
}
</script>

<style lang="scss">
.slm-bom-file { flex: 1 1 240px; max-width: 420px; }
</style>
