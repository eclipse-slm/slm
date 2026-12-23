<template>
  <base-empty-state
    v-if="!vendors?.length"
    icon="mdi-briefcase-outline"
    :title="$t('admin.vendors.empty')"
    :text="$t('admin.vendors.emptyText')"
  />
  <base-material-card v-else>
    <v-data-table
      class="slm-stack vendor-table"
      :headers="headers"
      :items="vendors"
      :items-per-page="25"
      :hide-default-footer="vendors.length <= 25"
      :cell-props="stackedCells"
      item-value="id"
      hover
      @click:row="(_event: unknown, row: {item: ServiceVendor}) => emit('serviceVendorClicked', row.item)"
    >
      <template #item.name="{ item }">
        <b>{{ item.name }}</b>
      </template>
      <template #item.id="{ item }">
        <span class="mono">{{ item.id }}</span>
      </template>
      <template #item.actions="{ item }">
        <RowActionsMenu :items="rowActions(item)" />
      </template>
    </v-data-table>
  </base-material-card>

  <service-vendor-create-or-edit-dialog
    :show="edited !== null"
    :edit-mode="edited?.id !== undefined"
    :service-vendor="edited"
    @canceled="edited = null"
    @confirmed="edited = null"
  />
  <ConfirmDialog
    :show="toDelete !== null"
    attention
    :title="$t('admin.vendors.deleteTitle')"
    :confirm-button-label="$t('admin.delete')"
    :cancel-button-label="$t('admin.cancel')"
    :confirm-loading="deleting"
    @canceled="toDelete = null"
    @confirmed="onDelete"
  >
    <template #content>
      <p>{{ $t('admin.vendors.deleteText', {name: toDelete?.name}) }}</p>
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
import type {ServiceVendor} from '@/api/service-management/client';
import ServiceManagementClient from '@/api/service-management/service-management-client';
import ConfirmDialog from '@/components/base/ConfirmDialog.vue';
import ServiceVendorCreateOrEditDialog from '@/components/service_vendors/ServiceVendorCreateOrEditDialog.vue';
import RowActionsMenu from '@/components/tables/RowActionsMenu.vue';
import {useServiceOfferingsStore} from '@/stores/serviceOfferingsStore';
import {apiErrorMessage} from '@/utils/apiError';
import {stackedCells} from '@/utils/stackedCells';
import {useToast} from '@/utils/toast';

const emit = defineEmits<{serviceVendorClicked: [vendor: ServiceVendor]}>();

const {t} = useI18n();
const $toast = useToast();
const store = useServiceOfferingsStore();

const edited = ref<ServiceVendor | null>(null);
const toDelete = ref<ServiceVendor | null>(null);
const deleting = ref(false);
const deleteError = ref('');

const vendors = computed(() => store.serviceVendors);
const headers = computed(() => [
  {title: t('admin.name'), key: 'name'},
  {title: t('admin.description'), key: 'description', sortable: false},
  {title: t('admin.id'), key: 'id'},
  {title: '', key: 'actions', sortable: false, align: 'end' as const},
]);

const rowActions = (vendor: ServiceVendor) => [
  {key: 'developers', title: t('admin.vendors.developers'), icon: 'mdi-account-multiple-outline', onClick: () => emit('serviceVendorClicked', vendor)},
  {key: 'edit', title: t('admin.edit'), icon: 'mdi-pencil', onClick: () => { edited.value = vendor; }},
  {key: 'delete', title: t('admin.delete'), icon: 'mdi-delete', color: 'error', onClick: () => {
    deleteError.value = '';
    toDelete.value = vendor;
  }},
];

async function onDelete() {
  if (!toDelete.value?.id) return;
  deleting.value = true;
  deleteError.value = '';
  try {
    await ServiceManagementClient.serviceVendorsApi.deleteServiceVendor(toDelete.value.id);
    $toast.info(t('admin.vendors.deleted'));
    toDelete.value = null;
    store.getServiceVendors();
  } catch (e) {
    logRequestError(e);
    deleteError.value = apiErrorMessage(e, t('admin.vendors.deleteFailed'));
  } finally {
    deleting.value = false;
  }
}

store.getServiceVendors();

defineExpose({add: () => { edited.value = {}; }});
</script>

<style scoped>
.vendor-table :deep(tbody tr) { cursor: pointer; }
</style>
