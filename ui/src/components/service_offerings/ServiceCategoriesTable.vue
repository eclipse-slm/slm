<template>
  <base-material-card :title="$t('catalog.categories.title')">
    <template #after-heading>
      <v-btn
        prepend-icon="mdi-plus"
        @click="onAddServiceCategoryClicked"
      >
        {{ $t('catalog.categories.add') }}
      </v-btn>
    </template>

    <p
      v-if="!serviceOfferingCategories?.length"
      class="text-muted mb-0"
    >
      {{ $t('catalog.categories.none') }}
    </p>
    <v-data-table
      v-else
      :headers="ServiceCategoriesTableHeaders"
      :items="serviceOfferingCategories"
      :hide-default-footer="serviceOfferingCategories.length <= 10"
    >
      <template #item.actions="{ item }">
        <RowActionsMenu :items="rowActions(item)" />
      </template>
    </v-data-table>

    <service-category-create-or-edit-dialog
      :show="showCreateOrEditServiceCategoryDialog"
      :edit-mode="editServiceCategory"
      :service-category="selectedServiceCategory"
      @canceled="onCreateOrEditDialogCanceled"
      @confirmed="onCreateOrEditDialogConfirmed"
    />
  </base-material-card>
</template>

<script>

import RowActionsMenu from "@/components/tables/RowActionsMenu.vue";
import ServiceCategoryCreateOrEditDialog from '@/components/service_offerings/ServiceCategoryCreateOrEditDialog'
import {useServiceOfferingsStore} from "@/stores/serviceOfferingsStore";
import logRequestError from "@/api/restApiHelper";
import {errorMessage} from "@/utils/changeRequests";
import ServiceManagementClient from "@/api/service-management/service-management-client";

export default {
    name: 'ServiceCategoriesTable',
    components: {RowActionsMenu, ServiceCategoryCreateOrEditDialog },
    setup(){
      const serviceOfferingsStore = useServiceOfferingsStore();
      return {serviceOfferingsStore};
    },
    data () {
      return {
        selectedServiceCategory: null,
        editServiceCategory: false,
        showCreateOrEditServiceCategoryDialog: false,
      }
    },
    computed: {
      serviceOfferingCategories() {
        return this.serviceOfferingsStore.serviceOfferingCategories
      },

      ServiceCategoriesTableHeaders () {
        return [
          { title: this.$t('catalog.wizard.name'), value: 'name', sortable: true },
          { title: 'Id', value: 'id', sortable: true },
          { title: '', key: 'actions', sortable: false, align: 'end' },
        ]
      },
    },
    created () {
      this.serviceOfferingsStore.getServiceOfferingCategories();
    },
    methods: {
      rowActions (item) {
        return [
          { key: 'edit', title: this.$t('buttons.Edit'), icon: 'mdi-pencil', onClick: () => this.onEditServiceCategoryClicked(item) },
          { key: 'delete', title: this.$t('catalog.delete'), icon: 'mdi-delete', color: 'error', onClick: () => this.onDeleteServiceCategoryClicked(item) },
        ]
      },
      onEditServiceCategoryClicked (serviceCategory) {
        this.selectedServiceCategory = serviceCategory
        this.editServiceCategory = true
        this.showCreateOrEditServiceCategoryDialog = true
      },
      onDeleteServiceCategoryClicked (serviceCategory) {
        ServiceManagementClient.serviceCategoriesApi.deleteServiceCategories(serviceCategory.id).then(() => {
          this.$toast.info(this.$t('catalog.categories.deleted'))
          this.serviceOfferingsStore.getServiceOfferingCategories();
        }).catch(error => {
          this.$toast.error([this.$t('catalog.categories.deleteFailed'), errorMessage(error)].filter(Boolean).join(': '))
          logRequestError(error)
        })
      },
      onAddServiceCategoryClicked () {
        this.selectedServiceCategory = {
          name: '',
        }
        this.editServiceCategory = false
        this.showCreateOrEditServiceCategoryDialog = true
      },
      onCreateOrEditDialogCanceled () {
        this.showCreateOrEditServiceCategoryDialog = false
        this.selectedServiceCategory = null
        this.editServiceCategory = false
      },
      onCreateOrEditDialogConfirmed () {
        this.showCreateOrEditServiceCategoryDialog = false
        this.selectedServiceCategory = null
        this.editServiceCategory = false

        this.serviceOfferingsStore.getServiceOfferingCategories();
      },
    },
  }
</script>
