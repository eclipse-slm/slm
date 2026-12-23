<template>
  <base-empty-state
    v-if="!categories?.length"
    icon="mdi-shape-outline"
    :title="$t('admin.categories.empty')"
    :text="$t('admin.categories.emptyText')"
  />
  <base-material-card v-else>
    <v-data-table
      class="slm-stack"
      :headers="headers"
      :items="categories"
      :items-per-page="25"
      :hide-default-footer="categories.length <= 25"
      :cell-props="stackedCells"
      item-value="id"
    >
      <template #item.actions="{ item }">
        <RowActionsMenu :items="rowActions(item)" />
      </template>
    </v-data-table>
  </base-material-card>

  <service-category-create-or-edit-dialog
    :show="edited !== null"
    :edit-mode="edited?.id !== undefined"
    :service-category="edited"
    @canceled="edited = null"
    @confirmed="edited = null"
  />
  <ConfirmDialog
    :show="toDelete !== null"
    attention
    :title="$t('admin.categories.deleteTitle')"
    :confirm-button-label="$t('admin.delete')"
    :cancel-button-label="$t('admin.cancel')"
    :confirm-loading="deleting"
    @canceled="toDelete = null"
    @confirmed="onDelete"
  >
    <template #content>
      <p>{{ $t('admin.categories.deleteText', {name: toDelete?.name}) }}</p>
      <v-alert
        v-if="deleteError"
        type="error"
      >
        {{ deleteError }}
      </v-alert>
    </template>
  </ConfirmDialog>
</template>

<script setup lang="ts">
import {computed, ref} from 'vue';
import {useI18n} from 'vue-i18n';
import logRequestError from '@/api/restApiHelper';
import type {ServiceOfferingCategory} from '@/api/service-management/client';
import ServiceManagementClient from '@/api/service-management/service-management-client';
import ConfirmDialog from '@/components/base/ConfirmDialog.vue';
import ServiceCategoryCreateOrEditDialog from '@/components/service_offerings/ServiceCategoryCreateOrEditDialog.vue';
import RowActionsMenu from '@/components/tables/RowActionsMenu.vue';
import {useServiceOfferingsStore} from '@/stores/serviceOfferingsStore';
import {apiErrorMessage} from '@/utils/apiError';
import {stackedCells} from '@/utils/stackedCells';
import {useToast} from '@/utils/toast';

const {t} = useI18n();
const $toast = useToast();
const store = useServiceOfferingsStore();

const edited = ref<ServiceOfferingCategory | null>(null);
const toDelete = ref<ServiceOfferingCategory | null>(null);
const deleting = ref(false);
const deleteError = ref('');

const categories = computed(() => store.serviceOfferingCategories);
const headers = computed(() => [
  {title: t('admin.name'), key: 'name'},
  {title: t('admin.id'), key: 'id'},
  {title: '', key: 'actions', sortable: false, align: 'end' as const},
]);

const rowActions = (category: ServiceOfferingCategory) => [
  {key: 'edit', title: t('admin.edit'), icon: 'mdi-pencil', onClick: () => { edited.value = category; }},
  {key: 'delete', title: t('admin.delete'), icon: 'mdi-delete', color: 'error', onClick: () => {
    deleteError.value = '';
    toDelete.value = category;
  }},
];

async function onDelete() {
  if (toDelete.value?.id === undefined) return;
  deleting.value = true;
  deleteError.value = '';
  try {
    await ServiceManagementClient.serviceCategoriesApi.deleteServiceCategories(toDelete.value.id);
    $toast.info(t('admin.categories.deleted'));
    toDelete.value = null;
    store.getServiceOfferingCategories();
  } catch (e) {
    logRequestError(e);
    deleteError.value = apiErrorMessage(e, t('admin.categories.deleteFailed'));
  } finally {
    deleting.value = false;
  }
}

store.getServiceOfferingCategories();

defineExpose({add: () => { edited.value = {}; }});
</script>
