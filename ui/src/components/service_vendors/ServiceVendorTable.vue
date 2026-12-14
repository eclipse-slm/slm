<template>
  <v-container
    fluid
    tag="section"
  >
    <!-- Service Vendors !-->
    <base-material-card color="secondary">
      <template #heading>
        <overview-heading text="ServiceVendors" />
      </template>

      <no-item-available-note
        v-if="serviceVendors == null || serviceVendors.length == 0"
        item="service vendors "
      />

      <v-data-table
        v-if="serviceVendors!= null && serviceVendors.length > 0"
        :footer-props="{
          'items-per-page-options': [5, 10, 20, -1],
          pageText: $t('vuetify.dataIterator.pageText'),
          'items-per-page-text': $t('vuetify.dataIterator.itemsPerPageText'),
          'items-per-page-all-text': $t('vuetify.dataIterator.itemsPerPageAllText')
        }"
        :headers="ServiceVendorsTableHeaders"
        item-key="id"
        :items="serviceVendors"
        @click:row="onRowClick"
      >
        <template #item.actions="{ item }">
          <RowActionsMenu :items="rowActions(item)" />
        </template>
      </v-data-table>
      <v-divider />
      <v-btn
        color="secondary"
        @click="onAddServiceVendorClicked"
      >
        Add Service Vendor
      </v-btn>
    </base-material-card>

    <service-vendor-create-or-edit-dialog
      :show="showCreateOrEditServiceVendorDialog"
      :edit-mode="editServiceVendor"
      :service-vendor="selectedServiceVendor"
      @canceled="onCreateOrEditDialogCanceled"
      @confirmed="onCreateOrEditDialogConfirmed"
    />
  </v-container>
</template>

<script>

import RowActionsMenu from "@/components/tables/RowActionsMenu.vue";
import ServiceVendorCreateOrEditDialog from '@/components/service_vendors/ServiceVendorCreateOrEditDialog'
import OverviewHeading from "@/components/base/OverviewHeading.vue";
import NoItemAvailableNote from "@/components/base/NoItemAvailableNote.vue";
import {useServiceOfferingsStore} from "@/stores/serviceOfferingsStore";
import ServiceManagementClient from "@/api/service-management/service-management-client";

export default {
    name: 'ServiceVendorTable',
    components: {RowActionsMenu, NoItemAvailableNote, OverviewHeading, ServiceVendorCreateOrEditDialog },
    emits: ['serviceVendorClicked'],
    setup(){
      const servicesOfferingsStore = useServiceOfferingsStore();
      return {servicesOfferingsStore};
    },
    data () {
      return {
        selectedServiceVendor: null,
        editServiceVendor: false,
        showCreateOrEditServiceVendorDialog: false,
      }
    },
    computed: {
      serviceVendors () {
        return this.servicesOfferingsStore.serviceVendors
      },
      ServiceVendorsTableHeaders () {
        return [
          { title: 'Name', key: 'name', sortable: true },
          { title: 'Description', key: 'description',  sortable: false },
          { title: 'Id', key: 'id', sortable: true },
          { title: 'Actions', key: 'actions', sortable: false, align: 'center' },
        ]
      },
    },
    created () {
      this.servicesOfferingsStore.getServiceVendors();
    },
    methods: {
      rowActions (item) {
        return [
          { key: 'edit', title: 'Edit', icon: 'mdi-pencil', onClick: () => this.onEditServiceVendorClicked(item) },
          { key: 'delete', title: 'Delete', icon: 'mdi-delete', color: 'error', onClick: () => this.onDeleteServiceVendorClicked(item) },
        ]
      },
      onEditServiceVendorClicked (serviceVendor) {
        this.selectedServiceVendor = serviceVendor
        this.editServiceVendor = true
        this.showCreateOrEditServiceVendorDialog = true
      },
      onDeleteServiceVendorClicked (serviceVendor) {
        this.selectedServiceVendor = null
        this.editServiceVendor = false
        ServiceManagementClient.serviceVendorsApi.deleteServiceVendor(serviceVendor.id).then(
          () => {
            this.$toast.info('Service vendor successfully deleted')
            this.servicesOfferingsStore.getServiceVendors();
          })
          .catch(exception => {
            this.$toast.error('Failed to create service offering')
            console.log('Service vendor deletion failed: ' + exception.response.data.message)
            console.log(exception)
          })
      },
      onAddServiceVendorClicked () {
        this.selectedServiceVendor = {
          name: 'New Service Vendor',
          description: 'My new service vendor',
        }
        this.editServiceVendor = false
        this.showCreateOrEditServiceVendorDialog = true
      },
      onCreateOrEditDialogCanceled () {
        this.showCreateOrEditServiceVendorDialog = false
        this.selectedServiceVendor = null
        this.editServiceVendor = false
      },
      onCreateOrEditDialogConfirmed () {
        this.showCreateOrEditServiceVendorDialog = false
        this.selectedServiceVendor = null
        this.editServiceVendor = false
        this.servicesOfferingsStore.getServiceVendors();
      },
      onRowClick(click, row){
        this.$emit('serviceVendorClicked', row.item)
      }
    },
  }
</script>

<style scoped>
</style>
