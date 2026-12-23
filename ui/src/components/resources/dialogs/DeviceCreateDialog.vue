<script setup lang="ts">
import { ref, onMounted, toRef } from 'vue';
import { useI18n } from 'vue-i18n';
import logRequestError from '@/api/restApiHelper';
import { useUserStore } from '@/stores/userStore';
import ConfirmDialog from "@/components/base/ConfirmDialog.vue";
import OwnerGroupSelect from "@/components/user/OwnerGroupSelect.vue";
import RemoteAccessForm from "@/components/resources/remoteaccess/RemoteAccessForm.vue";
import {RemoteAccessFormData} from "@/components/resources/remoteaccess/RemoteAccessTypes";
import { remoteAccessHandler } from "@/components/resources/remoteaccess/RemoteAccessHandler";
import DeviceCreateDeviceDetailsForm from "@/components/resources/dialogs/DeviceCreateDeviceDetailsForm";
import { DeviceDetailsForm } from "@/components/resources/dialogs/DeviceDialogCreateTypes";
import {useToast} from "@/utils/toast";
import ResourceManagementClient from "@/api/resource-management/resource-management-client";
import resourceQueryApi from "@/api/resource-management/resourceQueryApi";

const props = defineProps({
  show: {
    type: Boolean,
    default: false
  }
});
const emit = defineEmits(['canceled', 'confirmed']);

const $toast = useToast();
const {t} = useI18n();

// Dialog visibility
const active = toRef(props, 'show');

// Wizard Config
const deviceDetailsLoading = ref(false);
const remoteAccessLoading = ref(false);

// Texts are keys, translated in the template
const stepperItems = [
  {
    title: 'devices.form.details',
    value: 1,
    backButtonText: 'devices.cancel',
    nextButtonText: 'devices.form.create',
    confirmAction: createResource,
    isValid: () => deviceDetailsForm.value.isFormValid,
    isLoading: () => deviceDetailsLoading.value
  },
  {
    title: 'devices.remoteAccess.title',
    value: 2,
    backButtonText: 'devices.skip',
    nextButtonText: 'devices.remoteAccess.add',
    confirmAction: addRemoteAccess,
    isValid: () => remoteAccessFormData.value.isFormValid,
    isLoading: () => remoteAccessLoading.value
  }
];
const currentStepNumber = ref(1);
const currentStepperItem = ref(stepperItems[currentStepNumber.value-1])

// Stores
const userStore = useUserStore();

// Refs
const deviceDetailsForm = ref<DeviceDetailsForm>({isFormValid: false, formData: {} });
const createdResourceId = ref<string | null>(null);
// Owner group of the device and its remote access; undefined = personal group
const ownerGroup = ref<string | undefined>(undefined);

// Lifecycle
onMounted(() => {
  currentStepperItem.value = stepperItems[0]
});

// Methods
function clearDialog() {
  deviceDetailsForm.value = {isFormValid: false, formData: {}};
  remoteAccessFormData.value = { isFormValid: false, formData: {} };
  createdResourceId.value = null;
  ownerGroup.value = undefined;
  currentStepNumber.value = 1;
  currentStepperItem.value = stepperItems[currentStepNumber.value-1];
}

function confirmDialog() {
  clearDialog();
  emit('confirmed');
}

function closeDialog() {
  clearDialog();
  emit('canceled');
}

const remoteAccessFormData = ref<RemoteAccessFormData>({ isFormValid: false, formData: {} });

function moveToNextStep() {
  if (currentStepNumber.value < stepperItems.length) {
    currentStepNumber.value += 1;
    currentStepperItem.value = stepperItems[currentStepNumber.value - 1]
  }
}

async function createResource() {
  if (!deviceDetailsForm.value.isFormValid) {
    $toast.error(t('devices.form.incomplete'));
    return;
  }
  deviceDetailsLoading.value = true;
  try {
    const response = await ResourceManagementClient.resourcesApi.addExistingResource({
      resourceHostname: deviceDetailsForm.value.formData.hostname,
      resourceIp: deviceDetailsForm.value.formData.ip,
      digitalNameplateV3: {
        uriOfTheProduct: deviceDetailsForm.value.formData.assetId ?? '',
        manufacturerName: deviceDetailsForm.value.formData.manufacturerName ?? '',
        manufacturerProductDesignation: deviceDetailsForm.value.formData.product ?? '',
        addressInformation: '',
      },
      fullPathOwnerGroupId: ownerGroup.value ?? userStore.fullPathUserGroupId
    });
    if (response.status === 201) {
      createdResourceId.value = response.data
      const locationId = deviceDetailsForm.value.formData.locationId;
      if (locationId) {
        await resourceQueryApi.setLocation({ids: [response.data]}, locationId).catch(e => {
          logRequestError(e);
          $toast.warning(t('devices.form.locationFailed'));
        });
      }
      $toast.info(t('devices.form.created'));
      moveToNextStep();
    }
    else {
      $toast.error(t('devices.form.createFailed'));
      console.error('Unexpected response while creating resource:', response);
    }
  } catch (e) {
    logRequestError(e);
  } finally {
    deviceDetailsLoading.value = false;
  }
}

async function addRemoteAccess() {
  if (!remoteAccessFormData.value.isFormValid) {
    $toast.error(t('devices.form.incomplete'));
    return;
  }
  if (!createdResourceId.value) {
    console.log("Created resource ID is not set, cannot add remote access");
    return;
  }
  remoteAccessLoading.value = true;
  try {
    await remoteAccessHandler().addRemoteAccess(
      createdResourceId.value,
      ownerGroup.value ?? userStore.fullPathUserGroupId,
      remoteAccessFormData.value
    );
    $toast.info(t('devices.remoteAccess.added'));
    confirmDialog()
  } catch (e) {
    logRequestError(e);
  } finally {
    remoteAccessLoading.value = false;
  }
}

function onNextButtonClicked() {
  currentStepperItem.value = stepperItems[currentStepNumber.value-1]
  currentStepNumber.value = currentStepperItem.value.value;

  const action = currentStepperItem.value.confirmAction;
  if (typeof action === 'function') {
    action();
  }
}
</script>

<template>
  <ConfirmDialog
    :show="active"
    :title="$t('devices.add')"
    :width="'800px'"
    :cancel-button-label="$t(currentStepperItem.backButtonText)"
    :confirm-button-label="$t(currentStepperItem.nextButtonText)"
    :confirm-button-disabled="!currentStepperItem.isValid()"
    :confirm-loading="currentStepperItem.isLoading()"
    @canceled="closeDialog"
    @confirmed="onNextButtonClicked()"
  >
    <template #content>
      <v-stepper
        :model-value="currentStepNumber"
        flat
      >
        <template #default>
          <v-stepper-header elevation="0">
            <template
              v-for="stepperItem in stepperItems"
              :key="`step-${stepperItem.value}`"
            >
              <v-stepper-item
                :complete="currentStepNumber > stepperItem.value"
                :step="`Step {{ n }}`"
                :value="stepperItem.value"
              >
                {{ $t(stepperItem.title) }}
              </v-stepper-item>

              <v-divider
                v-if="stepperItem.value !== stepperItems.length"
                :key="stepperItem.value"
              />
            </template>
          </v-stepper-header>

          <v-stepper-window
            v-model="currentStepNumber"
            elevation="0"
          >
            <v-stepper-window-item :value="1">
              <OwnerGroupSelect v-model="ownerGroup" />
              <DeviceCreateDeviceDetailsForm
                v-model="deviceDetailsForm"
              />
            </v-stepper-window-item>

            <v-stepper-window-item :value="2">
              <RemoteAccessForm
                v-model="remoteAccessFormData"
              />
            </v-stepper-window-item>
          </v-stepper-window>
        </template>
      </v-stepper>
    </template>
  </ConfirmDialog>
</template>

<style scoped>
.v-stepper-header {
  box-shadow: 0 1px 0 0 rgba(var(--v-theme-primary), 0.3) !important;
}
</style>
