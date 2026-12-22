<script setup lang="ts">

import {computed, onMounted, ref} from 'vue';
import {useI18n} from 'vue-i18n';
import ResourceManagementClient from "@/api/resource-management/resource-management-client";
import {ResourceCredentialReadDTO, ResourceCredentialScope} from "@/api/resource-management/client";
import { useToast } from '@/utils/toast';
import ConfirmDialog from '@/components/base/ConfirmDialog.vue';
import PlatformManagementClient from "@/api/platform-management/platform-management-client";
import CredentialDisplay from '@/components/credentials/CredentialDisplay.vue';

const props = defineProps({
  resourceId: {
    type: String,
    required: true,
  },
});

const $toast = useToast();
const {t} = useI18n();

const credentials = ref<ResourceCredentialReadDTO[]>([]);
const loading = ref(false);
const error = ref<string | null>(null);
const selectedScope = ref<ResourceCredentialScope | null>(null);

const showConfirmDeleteDialog = ref(false);

const scopeOptions = [ResourceCredentialScope.RemoteAccess, ResourceCredentialScope.FirmwareUpdate];

const selectedCredentialIds = ref<string[]>([]);

const tableHeaders = computed(() => [
  { title: t('profile.credentials.name'), value: 'name' },
  { title: t('profile.credentials.type'), value: 'data.credentialDataType' },
  { title: t('profile.credentials.scopes'), value: 'scopes' },
  { title: t('profile.credentials.id'), value: 'id' },
]);
const deleting = ref(false);


async function deleteSelectedCredentials() {
  if (!selectedCredentialIds.value.length) return;
  deleting.value = true;
  try {
    await Promise.allSettled(
      selectedCredentialIds.value.map((id) => PlatformManagementClient.credentialsApi.deleteCredential(id))
    );
    await loadCredentialsOfResource();
    selectedCredentialIds.value = [];
    $toast.success(t('devices.credentials.deleted'));
  } catch (_e) {
    console.error('Error deleting credentials', _e);
    $toast.error(t('devices.credentials.deleteFailed'));
  } finally {
    deleting.value = false;
  }
}

function onDeleteClicked() {
  if (!selectedCredentialIds.value.length) return;
  showConfirmDeleteDialog.value = true;
}

async function onConfirmDelete() {
  showConfirmDeleteDialog.value = false;
  await deleteSelectedCredentials();
}

onMounted(() => {
  loadCredentialsOfResource()
});

function loadCredentialsOfResource() {
  loading.value = true;
  ResourceManagementClient.credentialsApi.getCredentialsOfResource(props.resourceId)
      .then((response) => {
        credentials.value = response.data ?? [];
      })
      .catch((err) => {
        error.value = err?.message ?? t('profile.credentials.loadFailed');
      })
      .finally(() => {
        loading.value = false;
      });
}

const filteredCredentials = computed(() => {
  // If no scope selected, show all
  if (!selectedScope.value) return credentials.value;
  const sel = String(selectedScope.value);
  return credentials.value.filter((c) => {
    const credential: ResourceCredentialReadDTO & { scopesRaw?: string[] } = c;
    const scopesArr: string[] = credential.scopesRaw ?? credential.scopes ?? [];
    return Array.isArray(scopesArr) && scopesArr.includes(sel);
  });
});

</script>

<template>
  <div>
    <v-row>
      <v-col cols="10" />
      <v-col
        cols="2"
        class="d-flex align-center justify-end ga-2"
      >
        <v-btn
          size="small"
          color="secondary"
          :disabled="!selectedCredentialIds.length || deleting"
          @click="onDeleteClicked"
        >
          <v-icon>
            mdi-delete
          </v-icon>
        </v-btn>
      </v-col>
    </v-row>

    <v-alert
      v-if="error"
      type="error"
      variant="tonal"
      density="comfortable"
    >
      {{ error }}
    </v-alert>

    <div v-else>
      <v-select
        v-model="selectedScope"
        :items="scopeOptions"
        :label="$t('devices.credentials.scope')"
        class="my-8"
        density="comfortable"
        clearable
        hide-details
        :placeholder="$t('devices.credentials.allScopes')"
      />

      <div
        v-if="loading"
        class="d-flex justify-center my-6"
      >
        <v-progress-circular
          indeterminate
          color="primary"
        />
      </div>

      <v-alert
        v-else-if="!filteredCredentials.length"
        type="info"
        variant="tonal"
        density="comfortable"
      >
        {{ $t('devices.credentials.none') }}
      </v-alert>

      <div v-else>
        <!-- Data table with expandable rows -->
        <v-data-table
          :items="filteredCredentials"
          :headers="tableHeaders"
          item-key="id"
          item-value="id"
          show-expand
          :model-value="selectedCredentialIds"
          show-select
          @update:model-value="val => selectedCredentialIds = val"
        >
          <template #item.name="{ item }">
            <span>{{ item.name || '-' }}</span>
          </template>
          <template #item.scopes="{ item }">
            <v-chip-group>
              <v-chip
                v-for="scope in ((item as any).scopesRaw ?? (item as any).scopes ?? [])"
                :key="scope"
                size="small"
                color="secondary"
                variant="tonal"
                class="ma-1"
              >
                {{ scope }}
              </v-chip>
            </v-chip-group>
          </template>

          <template #expanded-row="{ item }">
            <tr>
              <td colspan="3">
                <v-card flat>
                  <v-card-text>
                    <credential-display
                      :credential="item"
                      hide-name
                    />
                  </v-card-text>
                </v-card>
              </td>
            </tr>
          </template>
        </v-data-table>
      </div>
    </div>

    <!-- Confirm delete dialog -->
    <ConfirmDialog
      :show="showConfirmDeleteDialog"
      :title="$t('devices.credentials.deleteTitle')"
      :text="$t('devices.credentials.deleteText', selectedCredentialIds.length)"
      :confirm-button-label="$t('devices.delete')"
      :cancel-button-label="$t('devices.cancel')"
      :attention="true"
      @canceled="showConfirmDeleteDialog = false"
      @confirmed="onConfirmDelete"
    />
  </div>
</template>

<style scoped>
pre {
  background: rgb(var(--v-theme-soft));
  padding: 8px;
  border-radius: 4px;
  font-size: 12px;
  overflow-x: auto;
}

</style>
