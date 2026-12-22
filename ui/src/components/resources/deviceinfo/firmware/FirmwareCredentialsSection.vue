<script setup lang="ts">
import { computed, ref, watch } from "vue";
import { useI18n } from "vue-i18n";
import { useToast } from "@/utils/toast";
import RowWithLabel from "@/components/base/RowWithLabel.vue";
import ProgressCircular from "@/components/base/ProgressCircular.vue";
import ConfirmDialog from "@/components/base/ConfirmDialog.vue";
import CredentialDisplay from "@/components/credentials/CredentialDisplay.vue";
import CredentialForm from "@/components/credentials/CredentialForm.vue";
import { CredentialFormData } from "@/components/credentials/CredentialTypes";
import PlatformManagementClient from "@/api/platform-management/platform-management-client";
import ResourceManagementClient from "@/api/resource-management/resource-management-client";
import { ResourceCredentialScope } from "@/api/resource-management/client";
import type {CredentialCreateRequest, CredentialReadDTO} from "@/api/platform-management/client";
import {useUserStore} from "@/stores/userStore";
import { SectionState, type SectionStateChangeEvent } from "@/components/resources/deviceinfo/firmware/sectionState";

const $toast = useToast();
const {t} = useI18n();

const props = defineProps({
  resourceId: {
    type: String,
    required: true,
  },
});


const emit = defineEmits<{ stateChanged: [SectionStateChangeEvent] }>();

const credentialsLoading = ref(false);
const firmwareCredentials = ref<CredentialReadDTO[]>([]);
const showDeleteCredentialDialog = ref(false);
const credentialToDeleteId = ref<string | null>(null);
const showCredentialDialog = ref(false);
const credentialFormData = ref<CredentialFormData>({ isFormValid: false, formData: {} });
const submittingCredential = ref(false);
const deleteCredentialIfOrphaned = ref(false);
const deleteCredentialLoading = ref(false);

const userStore = useUserStore();

watch(
  () => props.resourceId,
  () => {
    if (!props.resourceId) {
      emit("stateChanged", { state: SectionState.Loaded });
      return;
    }
    loadFirmwareCredentials();
  },
  { immediate: true }
);


function loadFirmwareCredentials() {
  credentialsLoading.value = true;
  emit("stateChanged", { state: SectionState.Loading });
  PlatformManagementClient.credentialsApi
    .getCredentialsOfEntity(props.resourceId, "RESOURCE")
    .then((response) => {
      const all = response?.data ?? [];
      firmwareCredentials.value = all.filter((c: CredentialReadDTO) =>
        Array.isArray(c.scopesRaw) &&
        c.scopesRaw.includes(ResourceCredentialScope.FirmwareUpdate)
      );
    })
    .catch((e) => {
      console.error("Error loading credentials:", e);
      $toast.error(t('devices.firmwareTab.credentialsLoadFailed'));
      emit("stateChanged", { state: SectionState.Error, message: t('devices.firmwareTab.credentialsLoadFailed') });
    })
    .finally(() => {
      credentialsLoading.value = false;
      emit("stateChanged", { state: SectionState.Loaded });
    });
}

const firstFirmwareCredential = computed(
  () => firmwareCredentials.value[0] ?? null
);

function requestDeleteCredential(credentialId: string) {
  credentialToDeleteId.value = credentialId;
  deleteCredentialIfOrphaned.value = false;
  showDeleteCredentialDialog.value = true;
}

// Function to unassign a credential from firmware update
async function unassignFirmwareUpdateCredential(credentialId: string, deleteOrphaned: boolean) {
  try {
    await ResourceManagementClient.resourcesUpdatesApi.unassignFirmwareUpdateCredentialFromResource(props.resourceId, credentialId, deleteOrphaned);
    $toast.success(t('devices.firmwareTab.credentialUnassigned'));
    loadFirmwareCredentials();
  } catch (error) {
    console.error("Error unassigning credential:", error);
    $toast.error(t('devices.firmwareTab.credentialUnassignFailed'));
  }
}

function confirmDeleteCredential() {
  if (!credentialToDeleteId.value) return;
  deleteCredentialLoading.value = true;
  unassignFirmwareUpdateCredential(credentialToDeleteId.value, deleteCredentialIfOrphaned.value)
    .finally(() => {
      deleteCredentialLoading.value = false;
      showDeleteCredentialDialog.value = false;
      credentialToDeleteId.value = null;
    });
}

// Function to assign a credential to firmware update
async function assignFirmwareUpdateCredential(credentialId: string) {
  try {
    await ResourceManagementClient.resourcesUpdatesApi.assignFirmwareUpdateCredentialToResource(props.resourceId, credentialId);
    $toast.success(t('devices.firmwareTab.credentialAssigned'));
    loadFirmwareCredentials();
  } catch (error) {
    console.error("Error assigning credential:", error);
    $toast.error(t('devices.firmwareTab.credentialAssignFailed'));
  }
}

// Updated function to handle creation and assignment
async function handleCredentialSubmission() {
  if (!credentialFormData.value) return;

  submittingCredential.value = true;
  try {
    if (credentialFormData.value.formData.useExisting && credentialFormData.value.formData.existingCredentialId) {
      // Assign existing credential
      await assignFirmwareUpdateCredential(credentialFormData.value.formData.existingCredentialId);
    } else if (credentialFormData.value.formData.data) {
      // Create new credential and assign
      const credentialId = globalThis.crypto?.randomUUID?.();
      if (!credentialId) {
        throw new Error('Unable to generate credential id');
      }
      const credentialCreateRequest = {
        credential: {
          id: credentialId,
          name: credentialFormData.value.formData.credentialName,
          scopesRaw: [ResourceCredentialScope.FirmwareUpdate],
          data: credentialFormData.value.formData.data,
        },
        entityLinks: [{
          entityId: props.resourceId,
          entityType: "RESOURCE",
        }],
        fullPathOwnerGroupId: userStore.fullPathUserGroupId
      } as CredentialCreateRequest;
      await PlatformManagementClient.credentialsApi.createOrUpdateCredential(credentialId, credentialCreateRequest);
      await assignFirmwareUpdateCredential(credentialId);
    }
    $toast.success(t('devices.firmwareTab.credentialAdded'));
  } catch (error) {
    console.error("Error adding credential for firmware update:", error);
    $toast.error(t('devices.firmwareTab.credentialAddFailed'));
  } finally {
    submittingCredential.value = false;
    showCredentialDialog.value = false;
    loadFirmwareCredentials();
  }
}

function openCredentialDialog() {
  credentialFormData.value = { isFormValid: false, formData: {} };
  showCredentialDialog.value = true;
}
</script>

<template>
  <RowWithLabel :label="$t('profile.credentials.title')">
    <template #content>
      <div v-if="credentialsLoading">
        <progress-circular
          size="20"
          width="2"
        />
      </div>
      <div v-else>
        <div v-if="firmwareCredentials.length === 0">
          {{ $t('devices.firmwareTab.noCredentials') }}
          <v-btn
            size="small"
            color="secondary"
            class="ml-2"
            @click="openCredentialDialog"
          >
            <v-icon>
              mdi-plus
            </v-icon>
          </v-btn>
        </div>
        <div v-else>
          <div style="display: flex; align-items: center; justify-content: flex-end; width: 100%;">
            <v-btn
              size="small"
              color="secondary"
              @click.stop="requestDeleteCredential(firstFirmwareCredential.id)"
            >
              <v-icon>
                mdi-delete
              </v-icon>
            </v-btn>
          </div>
          <div class="mt-2">
            <CredentialDisplay :credential="firstFirmwareCredential" />
          </div>
        </div>
      </div>
    </template>
  </RowWithLabel>

  <ConfirmDialog
    :show="showCredentialDialog"
    :title="$t('devices.firmwareTab.addCredential')"
    :confirm-button-label="$t('devices.firmwareTab.addConfirm')"
    :cancel-button-label="$t('devices.cancel')"
    :confirm-loading="submittingCredential"
    :width="'30%'"
    @confirmed="handleCredentialSubmission"
    @canceled="showCredentialDialog = false"
  >
    <template #content>
      <CredentialForm
        v-model="credentialFormData"
        :allow-existing="true"
        @changed="credentialFormData = $event"
      />
    </template>
  </ConfirmDialog>

  <ConfirmDialog
    :show="showDeleteCredentialDialog"
    :title="$t('devices.firmwareTab.removeCredential')"
    :confirm-button-label="$t('devices.firmwareTab.removeConfirm')"
    :cancel-button-label="$t('devices.cancel')"
    :attention="true"
    :confirm-loading="deleteCredentialLoading"
    @confirmed="confirmDeleteCredential"
    @canceled="showDeleteCredentialDialog = false"
  >
    <template #content>
      <div>
        <div class="mb-4">
          {{ $t('devices.firmwareTab.removeCredentialText') }}
        </div>
        <v-checkbox
          v-model="deleteCredentialIfOrphaned"
          :label="$t('devices.credentials.deleteOrphaned')"
          density="comfortable"
          hide-details
        />
      </div>
    </template>
  </ConfirmDialog>
</template>
