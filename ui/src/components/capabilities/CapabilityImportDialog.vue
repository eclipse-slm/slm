<script setup lang="ts">
import { computed, ref, watch } from 'vue';
import { useI18n } from 'vue-i18n';
import { apiErrorMessage } from '@/utils/apiError';
import { useToast } from '@/utils/toast';
import ResourceManagementClient from '@/api/resource-management/resource-management-client';
import logRequestError from '@/api/restApiHelper';
import ConfirmDialog from '@/components/base/ConfirmDialog.vue';
import { capabilityToFormData, DEFAULT_BRANCH } from './capabilityForm';
import type { CapabilityFormData, ImportedCapability } from './capabilityForm';

const DEFAULT_FILE_PATH = 'capability.json';

const props = defineProps<{ show: boolean }>();
const emit = defineEmits<{
  (e: 'imported', value: CapabilityFormData): void;
  (e: 'canceled'): void;
}>();

const { t } = useI18n();
const $toast = useToast();

const repositoryUrl = ref('');
const branch = ref(DEFAULT_BRANCH);
const filePath = ref(DEFAULT_FILE_PATH);
const loading = ref(false);
// Bumped whenever the dialog closes, so a response that arrives after cancel is ignored
let requestId = 0;

const urlRule = (v: string) => /^https?:\/\/\S+$/i.test((v ?? '').trim()) || t('admin.capabilities.urlInvalid');
const isUrlValid = computed(() => urlRule(repositoryUrl.value) === true);

// Start from the defaults each time the dialog opens
watch(() => props.show, (open) => {
  if (!open) {
    requestId++;
    loading.value = false;
    return;
  }
  repositoryUrl.value = '';
  branch.value = DEFAULT_BRANCH;
  filePath.value = DEFAULT_FILE_PATH;
});

async function importCapability() {
  if (!isUrlValid.value) return;
  const id = ++requestId;
  loading.value = true;
  try {
    const response = await ResourceManagementClient.capabilityApi.importCapabilityFromGit({
      repositoryUrl: repositoryUrl.value.trim(),
      branch: branch.value.trim(),
      filePath: filePath.value.trim() || DEFAULT_FILE_PATH,
    });
    if (id !== requestId) return;
    if (!response.data || typeof response.data !== 'object') {
      $toast.error(t('admin.capabilities.importFailed'));
      return;
    }
    emit('imported', capabilityToFormData(response.data as ImportedCapability));
  } catch (e) {
    if (id !== requestId) return;
    logRequestError(e);
    $toast.error(apiErrorMessage(e, t('admin.capabilities.importFailed')));
  } finally {
    if (id === requestId) loading.value = false;
  }
}
</script>

<template>
  <ConfirmDialog
    :show="show"
    :title="$t('admin.capabilities.importTitle')"
    width="600px"
    :cancel-button-label="$t('admin.cancel')"
    :confirm-button-label="$t('admin.capabilities.import')"
    :confirm-button-disabled="!isUrlValid"
    :confirm-loading="loading"
    @canceled="emit('canceled')"
    @confirmed="importCapability"
  >
    <template #content>
      <v-text-field
        v-model="repositoryUrl"
        :label="$t('admin.capabilities.repositoryUrl')"
        required
        :rules="[urlRule]"
      />
      <v-text-field
        v-model="branch"
        :label="$t('admin.capabilities.tag')"
        :hint="$t('admin.capabilities.tagHint')"
        persistent-hint
      />
      <v-expansion-panels
        variant="accordion"
        class="mt-4"
      >
        <v-expansion-panel :title="$t('admin.capabilities.advanced')">
          <v-expansion-panel-text>
            <v-text-field
              v-model="filePath"
              :label="$t('admin.capabilities.filePath')"
              :placeholder="DEFAULT_FILE_PATH"
              :hint="$t('admin.capabilities.filePathHint')"
              persistent-hint
            />
          </v-expansion-panel-text>
        </v-expansion-panel>
      </v-expansion-panels>
    </template>
  </ConfirmDialog>
</template>
