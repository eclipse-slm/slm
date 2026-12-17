<template>
  <div>
    <!-- Outside the instance list: a waiting deployment has no instance yet -->
    <gated-service-jobs-table class="mb-4" />

    <base-material-card>
      <template #heading>
        <overview-heading text="Service Instances" />
      </template>

      <no-item-available-note
        v-if="!Object.keys(services).length"
        item="services"
      />
      <v-card-text v-else>
        <service-instances-table
          class="mt-0 flex"
          @service-instance-clicked="onServiceInstanceClicked"
        />
      </v-card-text>
    </base-material-card>

    <service-instance-details-dialog
      :service-instance="selectedServiceInstance"
      @closed="selectedServiceInstance = null"
    />
  </div>
</template>

<script>

import ServiceInstancesTable from '@/components/services/ServiceInstancesTable'
import OverviewHeading from "@/components/base/OverviewHeading.vue";
import NoItemAvailableNote from "@/components/base/NoItemAvailableNote.vue";
import ServiceInstanceDetailsDialog from "@/components/services/dialog/ServiceInstanceDetailsDialog.vue";
import {useServiceInstancesStore} from "@/stores/serviceInstancesStore";
import GatedServiceJobsTable from "@/components/services/GatedServiceJobsTable.vue";
import {useGatedJobsStore} from "@/stores/gatedJobsStore";

export default {
    name: 'ServiceInstancesOverview',
    components: {
      GatedServiceJobsTable,
      ServiceInstanceDetailsDialog,
      OverviewHeading,
      ServiceInstancesTable,
      NoItemAvailableNote
    },
    setup(){
      const serviceInstancesStore = useServiceInstancesStore();
      const gatedJobsStore = useGatedJobsStore();
      return {serviceInstancesStore, gatedJobsStore};
    },
    data () {
      return {
        selectedServiceInstance: null
      }
    },
    computed: {
      services () {
        return this.serviceInstancesStore.services
      },
    },
    mounted () {
      this.gatedJobsStore.startPolling()
    },
    beforeUnmount () {
      this.gatedJobsStore.stopPolling()
    },
    methods: {
      onServiceInstanceClicked (serviceInstance) {
        this.selectedServiceInstance = serviceInstance
      },
    }
  }
</script>
