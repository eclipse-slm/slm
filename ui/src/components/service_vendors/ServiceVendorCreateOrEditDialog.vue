<template>
  <confirm-dialog
    :show="show && serviceVendorUpdate != null"
    :title="$t(editMode ? 'catalog.vendors.editVendor' : 'catalog.vendors.newVendor')"
    width="480"
    :confirm-button-label="$t(editMode ? 'catalog.save' : 'catalog.create')"
    :cancel-button-label="$t('buttons.Cancel')"
    :confirm-loading="saving"
    @canceled="$emit('canceled')"
    @confirmed="onConfirmedClicked"
  >
    <template #content>
      <v-text-field
        v-model="serviceVendorUpdate.name"
        :label="$t('catalog.wizard.name')"
        :error-messages="nameMissing && !serviceVendorUpdate.name?.trim() ? $t('catalog.validation.required') : []"
      />
      <v-textarea
        v-model="serviceVendorUpdate.description"
        :label="$t('catalog.wizard.description')"
        rows="3"
        auto-grow
      />
      <div class="d-flex align-center ga-4">
        <v-avatar
          size="56"
          :image="getImageUrl(serviceVendorUpdate.logo)"
          :icon="serviceVendorUpdate.logo ? undefined : 'mdi-briefcase-outline'"
        />
        <v-file-input
          accept="image/*"
          prepend-icon=""
          prepend-inner-icon="mdi-image-outline"
          :label="$t('catalog.vendors.logo')"
          hide-details
          @update:model-value="loadServiceVendorLogo"
        />
      </div>
    </template>
  </confirm-dialog>
</template>

<script>
import ConfirmDialog from "@/components/base/ConfirmDialog.vue";
import getImageUrl from '@/utils/imageUtil'
import {errorMessage} from "@/utils/changeRequests";
import {useServiceOfferingsStore} from "@/stores/serviceOfferingsStore";
import ServiceManagementClient from "@/api/service-management/service-management-client";
import logRequestError from "@/api/restApiHelper";

export default {
  name: 'ServiceVendorCreateOrEditDialog',
  components: {ConfirmDialog},
  props: {
    show: {
      type: Boolean,
      default: false
    },
    editMode: {
      type: Boolean,
      default: false
    },
    serviceVendor: {
      type: Object,
      default: null
    },
  },
  emits: ['canceled', 'confirmed'],
  data () {
    return {
      serviceVendorUpdate: null,
      nameMissing: false,
      saving: false,
    }
  },
  watch: {
    show: {
      immediate: true,
      handler (show) {
        if (show) {
          this.serviceVendorUpdate = JSON.parse(JSON.stringify(this.serviceVendor))
          this.nameMissing = false
        }
      },
    },
  },
  methods: {
    getImageUrl (imageData) { return getImageUrl(imageData) },
    loadServiceVendorLogo (file) {
      if (!file) {
        return
      }
      const reader = new FileReader()
      reader.onload = () => {
        this.serviceVendorUpdate.logo = reader.result
      }
      reader.readAsDataURL(file)
    },

    async onConfirmedClicked () {
      if (!this.serviceVendorUpdate.name?.trim()) {
        this.nameMissing = true
        return
      }
      const vendor = {...this.serviceVendorUpdate}
      if (vendor.logo?.includes('image/')) {
        vendor.logo = vendor.logo.slice(vendor.logo.indexOf(',') + 1)
      }

      this.saving = true
      try {
        const api = ServiceManagementClient.serviceVendorsApi
        await (this.editMode ? api.createOrUpdateServiceVendorWithId(vendor.id, vendor) : api.createServiceVendor(vendor))
        this.$toast.info(this.$t(this.editMode ? 'catalog.vendors.vendorUpdated' : 'catalog.vendors.vendorCreated'))
        useServiceOfferingsStore().getServiceVendors();
        this.$emit('confirmed', vendor)
      } catch (error) {
        this.$toast.error([this.$t('catalog.vendors.vendorFailed'), errorMessage(error)].filter(Boolean).join(': '))
        logRequestError(error)
      } finally {
        this.saving = false
      }
    },
  }
}
</script>
