<template>
  <ConfirmDialog
    :show="show"
    :title="$t(editMode ? 'admin.categories.editTitle' : 'admin.categories.addTitle')"
    :confirm-button-label="$t(editMode ? 'admin.save' : 'admin.create')"
    :cancel-button-label="$t('admin.cancel')"
    :confirm-button-disabled="!name.trim()"
    :confirm-loading="saving"
    @canceled="$emit('canceled')"
    @confirmed="save"
  >
    <template #content>
      <v-text-field
        v-model="name"
        :label="$t('admin.name')"
        autofocus
        @keydown.enter="name.trim() && save()"
      />
      <v-alert
        v-if="error"
        type="error"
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
import type {ServiceOfferingCategory} from '@/api/service-management/client';
import ServiceManagementClient from '@/api/service-management/service-management-client';
import ConfirmDialog from '@/components/base/ConfirmDialog.vue';
import {useServiceOfferingsStore} from '@/stores/serviceOfferingsStore';
import {apiErrorMessage} from '@/utils/apiError';
import {useToast} from '@/utils/toast';

const props = withDefaults(defineProps<{
  show?: boolean;
  editMode?: boolean;
  serviceCategory?: ServiceOfferingCategory | null;
}>(), {show: false, editMode: false, serviceCategory: null});
const emit = defineEmits<{canceled: [], confirmed: [category: ServiceOfferingCategory]}>();

const {t} = useI18n();
const $toast = useToast();
const name = ref('');
const saving = ref(false);
const error = ref('');

watch(() => props.show, show => {
  if (show) {
    name.value = props.serviceCategory?.name ?? '';
    error.value = '';
  }
}, {immediate: true});

async function save() {
  const category = {...props.serviceCategory, name: name.value.trim()};
  saving.value = true;
  error.value = '';
  try {
    if (props.editMode) {
      await ServiceManagementClient.serviceCategoriesApi.createOrUpdateServiceCategory(category);
    } else {
      // On creation the backend assigns the id of the category
      const {data} = await ServiceManagementClient.serviceCategoriesApi.createServiceCategory(category);
      category.id = data?.serviceCategoryId ?? category.id;
    }
    $toast.info(t(props.editMode ? 'admin.categories.updated' : 'admin.categories.created'));
    useServiceOfferingsStore().getServiceOfferingCategories();
    emit('confirmed', category);
  } catch (e) {
    logRequestError(e);
    error.value = apiErrorMessage(e, t('admin.categories.saveFailed'));
  } finally {
    saving.value = false;
  }
}
</script>
