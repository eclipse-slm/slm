<template>
  <confirm-dialog
    :show="show && serviceCategoryUpdate != null"
    :title="$t(editMode ? 'catalog.categories.edit' : 'catalog.categories.new')"
    :confirm-button-label="$t(editMode ? 'catalog.save' : 'catalog.create')"
    :cancel-button-label="$t('buttons.Cancel')"
    :confirm-button-disabled="!serviceCategoryUpdate?.name?.trim()"
    @canceled="$emit('canceled')"
    @confirmed="onConfirmedClicked"
  >
    <template #content>
      <v-text-field
        v-model="serviceCategoryUpdate.name"
        :label="$t('catalog.wizard.name')"
        autofocus
        hide-details
      />
    </template>
  </confirm-dialog>
</template>

<script>
import ConfirmDialog from "@/components/base/ConfirmDialog.vue";
import {useServiceOfferingsStore} from "@/stores/serviceOfferingsStore";
import ServiceManagementClient from "@/api/service-management/service-management-client";
import logRequestError from "@/api/restApiHelper";
import {errorMessage} from "@/utils/changeRequests";

export default {
  name: 'ServiceCategoryCreateOrEditDialog',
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
    serviceCategory: {
      type: Object,
      default: null
    }
  },
  emits: ['canceled', 'confirmed'],
  data () {
    return {
      serviceCategoryUpdate: null,
    }
  },
  watch: {
    show: {
      immediate: true,
      handler (show) {
        if (show) {
          this.serviceCategoryUpdate = {...this.serviceCategory}
        }
      },
    },
  },
  methods: {
    async onConfirmedClicked () {
      const api = ServiceManagementClient.serviceCategoriesApi
      try {
        const response = await (this.editMode
          ? api.createOrUpdateServiceCategory(this.serviceCategoryUpdate)
          : api.createServiceCategory(this.serviceCategoryUpdate))
        this.$toast.info(this.$t(this.editMode ? 'catalog.categories.updated' : 'catalog.categories.created'))
        useServiceOfferingsStore().getServiceOfferingCategories();

        // On creation the backend assigns the id of the category
        const serviceCategory = { ...this.serviceCategoryUpdate }
        if (!this.editMode && response?.data?.serviceCategoryId != null) {
          serviceCategory.id = response.data.serviceCategoryId
        }
        this.$emit('confirmed', serviceCategory)
      } catch (error) {
        this.$toast.error([this.$t('catalog.categories.failed'), errorMessage(error)].filter(Boolean).join(': '))
        logRequestError(error)
      }
    },
  }
}
</script>
