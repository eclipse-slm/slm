<template>
  <v-dialog
    v-model="active"
    width="400"
    @click:outside="$emit('canceled')"
  >
    <template v-if="serviceCategoryUpdate != null">
      <v-card>
        <v-toolbar
          color="primary"
          theme="dark"
        >
          Create new service category
        </v-toolbar>
        <v-card-text>
          <v-container class="pa-8">
            <v-text-field
              v-model="serviceCategoryUpdate.name"
              label="Name"
              required
              prepend-icon="mdi-account"
            />
          </v-container>
        </v-card-text>
        <v-card-actions class="justify-center">
          <v-btn
            variant="elevated"
            color="error"
            @click="$emit('canceled')"
          >
            Cancel
          </v-btn>
          <v-spacer />
          <v-btn
            variant="elevated"
            color="info"
            @click="onConfirmedClicked"
          >
            <div v-if="editMode">
              Update
            </div>
            <div v-else>
              Create
            </div>
          </v-btn>
        </v-card-actions>
      </v-card>
    </template>
  </v-dialog>
</template>

<script>

import {toRef} from 'vue'
import {useServiceOfferingsStore} from "@/stores/serviceOfferingsStore";
import ServiceManagementClient from "@/api/service-management/service-management-client";

export default {
    name: 'ServiceCategoryCreateOrEditDialog',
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
    setup(props){
      const active = toRef(props, 'show')
      return{
        active
      }
    },
    data () {
      return {
      }
    },
    computed: {
      serviceCategoryUpdate () {
        return JSON.parse(JSON.stringify(this.serviceCategory))
      },
    },
    methods: {
      onConfirmedClicked () {
        let apiCall
        if (this.editMode) {
          apiCall = ServiceManagementClient.serviceCategoriesApi.createOrUpdateServiceCategory(this.serviceCategoryUpdate)
        } else {
          apiCall = ServiceManagementClient.serviceCategoriesApi.createServiceCategory(this.serviceCategoryUpdate)
        }

        apiCall.then(response => {
          if (this.editMode) {
            this.$toast.info('Service category successfully updated')
          } else {
            this.$toast.info('Service category successfully created')
          }

          const serviceOfferingsStore = useServiceOfferingsStore();
          serviceOfferingsStore.getServiceOfferingCategories();

          // On creation the backend assigns the id of the category
          const serviceCategory = { ...this.serviceCategoryUpdate }
          if (!this.editMode && response?.data?.serviceCategoryId != null) {
            serviceCategory.id = response.data.serviceCategoryId
          }
          this.$emit('confirmed', serviceCategory)
        }).catch(exception => {
          this.$toast.error('Failed to create service category')
          console.log('Service category creation failed: ' + exception.response.data.message)
          console.log(exception)
        })
      },
    }
  }
</script>
