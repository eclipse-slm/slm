<script setup lang="ts">
import ConfirmDialog from "@/components/base/ConfirmDialog.vue";
import {ref, computed} from "vue";
import {useI18n} from "vue-i18n";
import logRequestError from "@/api/restApiHelper";
import {useToast} from "@/utils/toast";
import {useUserStore} from "@/stores/userStore";
import RemoteAccessForm from './RemoteAccessForm.vue';
import {RemoteAccessFormData} from "@/components/resources/remoteaccess/RemoteAccessTypes";
import { remoteAccessHandler } from '@/components/resources/remoteaccess/RemoteAccessHandler';

const props = defineProps({
  show: {
    type: Boolean,
    default: false
  },
  resourceId: {
    type: String,
    required: true
  }
});

const emit = defineEmits(['canceled', 'confirmed']);

const $toast = useToast();
const {t} = useI18n();
const active = computed(() => props.show);

// Stores
const userStore = useUserStore();

// Form Data
const remoteAccessFormData = ref<RemoteAccessFormData>({ isFormValid: false, formData: {} });

// Handler
const { addRemoteAccess } = remoteAccessHandler();

// Event Handling
const confirmLoading = ref(false);
const onConfirmClicked = async () => {
  if (confirmLoading.value) {
    return;
  }
  confirmLoading.value = true;
  try {
    try {
      await addRemoteAccess(props.resourceId, userStore.fullPathUserGroupId, remoteAccessFormData.value);
      $toast.info(t('devices.remoteAccess.added'));
      emit('confirmed');
    } catch (e: unknown) {
      $toast.error((e instanceof Error ? e.message : '') || t('devices.remoteAccess.addFailed'));
    }
  } catch (e) {
    $toast.error(t('devices.remoteAccess.addFailed'));
    logRequestError(e);
  } finally {
    confirmLoading.value = false;
  }
};
</script>

<template>
  <confirm-dialog
    :show="active"
    :title="$t('devices.remoteAccess.add')"
    :cancel-button-label="$t('devices.cancel')"
    :confirm-button-label="$t('devices.remoteAccess.addConfirm')"
    width="30%"
    :confirm-button-disabled="!remoteAccessFormData.isFormValid"
    :confirm-loading="confirmLoading"
    @canceled="$emit('canceled');"
    @confirmed="onConfirmClicked"
  >
    <template #content>
      <RemoteAccessForm
        v-model="remoteAccessFormData"
      />
    </template>
  </confirm-dialog>
</template>

<style scoped>

</style>