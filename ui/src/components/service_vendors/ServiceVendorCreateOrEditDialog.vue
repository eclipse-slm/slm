<template>
  <ConfirmDialog
    :show="show"
    width="500"
    :title="$t(editMode ? 'admin.vendors.editTitle' : 'admin.vendors.addTitle')"
    :confirm-button-label="$t(editMode ? 'admin.save' : 'admin.create')"
    :cancel-button-label="$t('admin.cancel')"
    :confirm-button-disabled="!vendor.name?.trim()"
    :confirm-loading="saving"
    @canceled="$emit('canceled')"
    @confirmed="save"
  >
    <template #content>
      <v-text-field
        v-model="vendor.name"
        :label="$t('admin.name')"
        autofocus
      />
      <v-text-field
        v-model="vendor.description"
        :label="$t('admin.description')"
      />
      <div class="d-flex align-center ga-4">
        <v-avatar
          size="56"
          rounded="lg"
          color="soft"
        >
          <v-img
            v-if="getImageUrl(vendor.logo)"
            :src="getImageUrl(vendor.logo)"
          />
          <v-icon
            v-else
            icon="mdi-briefcase-outline"
          />
        </v-avatar>
        <v-file-input
          accept="image/*"
          :label="$t('admin.vendors.logo')"
          prepend-icon=""
          prepend-inner-icon="mdi-image-outline"
          hide-details
          @update:model-value="loadLogo"
        />
      </div>
      <v-alert
        v-if="error"
        type="error"
        class="mt-4"
      >
        {{ error }}
      </v-alert>
    </template>
  </ConfirmDialog>
</template>

<script setup lang="ts">
import {ref, watch} from 'vue';
import {useI18n} from 'vue-i18n';
import logRequestError from '@/api/restApiHelper';
import type {ServiceVendor} from '@/api/service-management/client';
import ServiceManagementClient from '@/api/service-management/service-management-client';
import ConfirmDialog from '@/components/base/ConfirmDialog.vue';
import {useServiceOfferingsStore} from '@/stores/serviceOfferingsStore';
import {apiErrorMessage} from '@/utils/apiError';
import getImageUrl from '@/utils/imageUtil';
import {useToast} from '@/utils/toast';

const props = withDefaults(defineProps<{
  show?: boolean;
  editMode?: boolean;
  serviceVendor?: ServiceVendor | null;
}>(), {show: false, editMode: false, serviceVendor: null});
const emit = defineEmits<{canceled: [], confirmed: [vendor: ServiceVendor]}>();

const {t} = useI18n();
const $toast = useToast();
const vendor = ref<ServiceVendor>({});
const saving = ref(false);
const error = ref('');

watch(() => props.show, show => {
  if (show) {
    vendor.value = {...props.serviceVendor};
    error.value = '';
  }
}, {immediate: true});

function loadLogo(files: File | File[] | null) {
  const file = [files ?? []].flat()[0];
  if (!file) return;
  const reader = new FileReader();
  reader.onload = () => { vendor.value.logo = reader.result as string; };
  reader.readAsDataURL(file);
}

async function save() {
  // The API expects the image without the prefix of the data URL
  const request = {...vendor.value, logo: vendor.value.logo?.replace(/^data:image\/[^,]*,/, '')};
  saving.value = true;
  error.value = '';
  try {
    if (props.editMode) {
      await ServiceManagementClient.serviceVendorsApi.createOrUpdateServiceVendorWithId(request.id!, request);
    } else {
      await ServiceManagementClient.serviceVendorsApi.createServiceVendor(request);
    }
    $toast.info(t(props.editMode ? 'admin.vendors.updated' : 'admin.vendors.created'));
    useServiceOfferingsStore().getServiceVendors();
    emit('confirmed', request);
  } catch (e) {
    logRequestError(e);
    error.value = apiErrorMessage(e, t('admin.vendors.saveFailed'));
  } finally {
    saving.value = false;
  }
}
</script>
