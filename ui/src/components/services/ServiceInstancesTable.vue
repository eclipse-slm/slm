<template>
  <v-container fluid>
    <v-row>
      <v-text-field
        v-model="searchServices"
        label="Search services"
        append-inner-icon="mdi-magnify"
        clearable
        variant="underlined"
      />
      <v-spacer />
      <v-btn
        class="ma-2"
        color="secondary"
        prepend-icon="mdi-update"
        :disabled="rolloutOfferingId === undefined"
        :title="selectedServiceInstanceIds.length > 0 && rolloutOfferingId === undefined ? $t('ServiceRollouts.bulkActionHint') : undefined"
        @click="rolloutDialog = true"
      >
        {{ $t('ServiceRollouts.bulkAction', {n: selectedServiceInstanceIds.length}) }}
      </v-btn>
      <v-spacer />
      <v-btn-toggle
        v-model="groupByServiceInstanceGroups"
        class="px-2 py-2"
        mandatory
        base-color="disable"
        @update:model-value="onGroupByServiceInstanceGroupsClicked"
      >
        <v-btn
          :color="groupByServiceInstanceGroups === 0 ? 'secondary' : 'disable'"
        >
          <v-icon color="white">
            mdi-ungroup
          </v-icon>
        </v-btn>
        <v-btn
          :color="groupByServiceInstanceGroups === 1 ? 'secondary' : 'disable'"
        >
          <v-icon color="white">
            mdi-group
          </v-icon>
        </v-btn>
      </v-btn-toggle>
    </v-row>

    <v-data-table
      id="table-service-instances"
      v-model="selectedServiceInstanceIds"
      :headers="headers"
      :items="groupedServices"
      item-value="id"
      show-select
      :search="searchServices"
      :row-props="rowClass"
      :group-by="groupByServiceInstanceGroups ? [{key: 'groupName'}] : []"
      @click:row="onServiceInstanceClicked"
    >
      <template #group-header="{ item, columns, toggleGroup, isGroupOpen }">
        <tr>
          <td :colspan="columns.length">
            <v-btn
              :icon="isGroupOpen(item) ? '$expand' : '$next'"
              class="ma-2"
              variant="text"
              @click="toggleGroup(item)"
            />
            {{ item.value }}
          </td>
        </tr>
      </template>

      <template #item.id="{ item : serviceInstance }">
        {{ serviceInstance.id }}
        <v-chip
          v-if="waitingJobOfServiceInstance(serviceInstance.id)"
          size="x-small"
          color="info"
          prepend-icon="mdi-calendar-clock"
          class="ml-1"
        >
          {{ $t(`ProductionWindows.JobTypes.${waitingJobOfServiceInstance(serviceInstance.id).type}`) }}:
          {{ $t('ProductionWindows.Jobs.Waiting') }}
        </v-chip>
      </template>

      <template #item.offering="{ item : serviceInstance }">
        <div
          cols="10"
          @click.stop="onServiceOfferingTextClicked(serviceInstance.serviceOfferingId)"
        >
          {{ getServiceOfferingText(serviceInstance) }}
        </div>
      </template>

      <template #item.ports="{ item }">
        <v-row>
          <v-col>
            <span>
              <a
                v-for="portLink in getPortLinks(item)"
                :key="portLink.text"
                :href="portLink.link"
                target="_blank"
                rel="noreferrer noopener"
                @click.stop=""
              >
                {{ portLink.text }}
              </a>
            </span>
          </v-col>
        </v-row>
      </template>

      <!-- Column: Tags -->
      <template #item.tags="{ item }">
        <v-chip
          v-for="tag in item.tags"
          :key="tag"
        >
          {{ tag }}
        </v-chip>
      </template>

      <template #item.resource="{ item : serviceInstance }">
        <span
          v-if="resourceById(serviceInstance.resourceId) !== undefined"
          @click.stop="onResourceTextClicked(serviceInstance.resourceId)"
        >
          {{ resourceById(serviceInstance.resourceId).hostname }}
        </span>
        <span v-else-if="clusterById(serviceInstance.resourceId) !== undefined">
          <v-icon
            icon="mdi-server-network"
            size="small"
          />
          {{ clusterById(serviceInstance.resourceId).name }}
        </span>
        <div v-else>
          -
        </div>
      </template>

      <!-- Column: Actions -->
      <template
        #item.actions="{ item : serviceInstance }"
      >
        <RowActionsMenu :items="serviceInstanceActions(serviceInstance)" />
      </template>
    </v-data-table>

    <service-instance-delete-dialog
      :service="serviceToDelete"
      :show="serviceToDelete != null"
      :dependency-warnings="deleteDependencyWarnings"
      @canceled="onServiceDeleteCanceled"
      @confirmed="onServiceDeleteConfirmed"
    />

    <DeviceInfoView
      :resource="selectedResource"
      @closed="selectedResource = null"
    />

    <ServiceRolloutDialog
      v-if="rolloutOfferingId !== undefined"
      :show="rolloutDialog"
      :service-offering-id="rolloutOfferingId"
      :service-instance-ids="selectedServiceInstanceIds"
      @closed="rolloutDialog = false"
    />

    <confirm-dialog
      v-if="serviceVersionChange.dialog"
      :show="serviceVersionChange.dialog"
      :title="`Change version of service instance '${serviceVersionChange.serviceInstance.id}'?`"
      @canceled="serviceVersionChange.dialog = false"
      @confirmed="onServiceInstanceVersionChangedConfirmed"
    >
      <template #content>
        Do you want to change to version '{{ serviceVersionChange.targetServiceVersion.version }}'?
        <v-alert
          v-if="serviceVersionChange.dependencyWarnings.length > 0"
          class="mt-4"
          type="warning"
          variant="tonal"
          density="compact"
          title="Dependencies between service offerings"
        >
          <div
            v-for="warning in serviceVersionChange.dependencyWarnings"
            :key="warning"
          >
            {{ warning }}
          </div>
        </v-alert>
      </template>
    </confirm-dialog>

    <ChangeRequestProposalDialog
      :show="changeRequestProposal !== null"
      :draft="changeRequestProposal?.draft"
      :reason="changeRequestProposal?.reason"
      @canceled="changeRequestProposal = null"
      @submitted="changeRequestProposal = null"
    />
  </v-container>
</template>

<script>
import ServiceInstanceDeleteDialog from '@/components/services/ServiceInstanceDeleteDialog.vue'
import DeviceInfoView from '@/components/resources/deviceinfo/DeviceInfoView.vue'
import RowActionsMenu from '@/components/tables/RowActionsMenu.vue'
import ConfirmDialog from "@/components/base/ConfirmDialog.vue";
import ServiceRolloutDialog from "@/components/service_rollouts/ServiceRolloutDialog.vue";
import {commonServiceOfferingId} from "@/components/service_rollouts/serviceRollouts";
import {serviceInstanceMixin} from "@/components/services/serviceInstanceMixin";
import {useServiceInstancesStore} from "@/stores/serviceInstancesStore";
import {useServiceOfferingsStore} from "@/stores/serviceOfferingsStore";
import {useResourceDevicesStore} from "@/stores/resourceDevicesStore";
import {useResourceClustersStore} from "@/stores/resourceClustersStore";
import {storeToRefs} from "pinia";
import ServiceManagementClient from "@/api/service-management/service-management-client";
import logRequestError from "@/api/restApiHelper";
import {useGatedJobsStore} from "@/stores/gatedJobsStore";
import {isWaitingForProductionWindow} from "@/utils/gatedJob";
import {removalDependencyWarnings, versionChangeDependencyWarnings} from "@/utils/offeringDependencies";
import ChangeRequestProposalDialog from "@/components/change_requests/ChangeRequestProposalDialog.vue";
import {errorMessage, isChangeRequestRequired} from "@/utils/changeRequests";

export default {
    name: 'ServiceInstancesTable',
    comments: {
      ServiceInstanceDeleteDialog,
    },
    components: { RowActionsMenu, ServiceInstanceDeleteDialog, DeviceInfoView, ConfirmDialog, ServiceRolloutDialog, ChangeRequestProposalDialog },
    mixins: [ serviceInstanceMixin ],
    emits: ['service-instance-clicked'],
    setup(){
      const serviceInstancesStore = useServiceInstancesStore();
      const serviceOfferingsStore = useServiceOfferingsStore();
      const resourceDevicesStore = useResourceDevicesStore();
      const {serviceInstanceGroupById} = storeToRefs(serviceInstancesStore)
      const {serviceOfferingById} = storeToRefs(serviceOfferingsStore)
      const {resourceById} = storeToRefs(resourceDevicesStore)
      const {clusterById} = storeToRefs(useResourceClustersStore())
      const gatedJobsStore = useGatedJobsStore()
      const {waitingJobOfServiceInstance} = storeToRefs(gatedJobsStore)
      return {serviceInstancesStore, resourceDevicesStore, gatedJobsStore, serviceOfferingById, serviceInstanceGroupById, resourceById, clusterById, waitingJobOfServiceInstance};
    },
    data () {
      return {
        headers: [
          { title: 'Id', key: 'id', sortable: true },
          { title: 'Service Offering', key: 'offering', sortable: true },
          { title: 'Ports', key: 'ports', sortable: true, width: '20%' },
          { title: 'Tags', key: 'tags', sortable: true },
          { title: 'Resource', key: 'resource', sortable: true },
          { title: 'Actions', key: 'actions', align: 'center' },
        ],
        serviceToDelete: null,
        selectedResource: null,
        resourceTextHover: false,
        availableVersionChangesOfServices: {},
        serviceVersionChangeDialog: false,
        serviceVersionChange: {
          dialog: false,
          serviceInstance: null,
          targetServiceVersion: null,
          dependencyWarnings: []
        },
        // set when change control rejects an update or undeploy: offers to submit it as a change request
        changeRequestProposal: null,
        deleteDependencyWarnings: [],
        groupedServices: [],
        groupByServiceInstanceGroups: 0,
        searchServices: undefined,
        selectedServiceInstanceIds: [],
        rolloutDialog: false
      }
    },
    computed: {
      services () {
        return this.serviceInstancesStore.services
      },
      /** Offering of the selected instances for a rollout; undefined if none or instances of several are selected. */
      rolloutOfferingId () {
        const selected = this.services.filter(service => this.selectedServiceInstanceIds.includes(service.id))
        return commonServiceOfferingId(selected)
      },

    },
    watch: {
      services: {
        handler () {
          this.rebuildGroupedServices()
          this.updateAvailableVersionChanges()
        },
        immediate: true,
        deep: true,
      },
      groupByServiceInstanceGroups () {
        this.rebuildGroupedServices()
      }
    },
    created() {
      this.rebuildGroupedServices()
      this.updateAvailableVersionChanges()
    },
    methods: {
      serviceInstanceActions (serviceInstance) {
        const versionChanges = this.availableVersionChangesOfServices[serviceInstance.id] ?? []
        return [
          {
            key: 'change-version',
            title: 'Change version',
            icon: 'mdi-upload',
            disabled: versionChanges.length === 0,
            children: [
              { key: 'versions', header: true, title: 'Available versions' },
              ...versionChanges.map(change => ({
                key: change.version,
                title: change.version,
                icon: change.changeType === 'UP' ? 'mdi-upload' : 'mdi-download',
                color: change.changeType === 'UP' ? 'success' : 'warning',
                onClick: () => this.onServiceInstanceVersionChangedClicked(serviceInstance, change),
              })),
            ],
          },
          { key: 'delete', title: 'Delete', icon: 'mdi-delete', color: 'error', disabled: serviceInstance.markedForDelete, onClick: () => this.onDeleteClicked(serviceInstance) },
        ]
      },
      rebuildGroupedServices () {
        if (this.groupByServiceInstanceGroups === 1) {
          this.groupedServices = []
          this.services.forEach(service => {
            if (service.groupIds.length === 0) {
              const serviceWithGroup = JSON.parse(JSON.stringify(service))
              serviceWithGroup.groupName = 'No group'
              serviceWithGroup.rowId = service.id + "_ungrouped"
              this.groupedServices.push(serviceWithGroup)
            } else {
              service.groupIds.forEach(groupId => {
                const serviceWithGroup = JSON.parse(JSON.stringify(service))
                serviceWithGroup.groupName = this.serviceInstanceGroupById(groupId).name
                serviceWithGroup.rowId = service.id + "_" + serviceWithGroup.groupName
                this.groupedServices.push(serviceWithGroup)
              })
            }
          })
        } else {
          this.groupedServices = this.services
        }
      },
      updateAvailableVersionChanges () {
        this.availableVersionChangesOfServices = {}
        this.services.forEach(service => {
          ServiceManagementClient.serviceInstancesApi.getAvailableVersionChangesForServiceInstance(service.id).then(response => {
            if (response.data && response.data.length > 0) {
              this.availableVersionChangesOfServices[service.id] = response.data;
            }
          }).catch(logRequestError)
        })
      },
      onDeleteClicked (clickedService) {
        this.serviceToDelete = clickedService
        this.deleteDependencyWarnings = []
        removalDependencyWarnings(ServiceManagementClient.serviceInstancesApi, clickedService.id).then(warnings => {
          if (this.serviceToDelete === clickedService) {
            this.deleteDependencyWarnings = warnings
          }
        })
      },
      onServiceDeleteCanceled () {
        this.serviceToDelete = null
        this.deleteDependencyWarnings = []
      },
      onServiceDeleteConfirmed () {
        const serviceInstance = this.serviceToDelete
        this.serviceToDelete = null
        ServiceManagementClient.serviceInstancesApi.deleteServiceInstance(serviceInstance.id).then(response => {
          if (isWaitingForProductionWindow(response)) {
            // The instance keeps running until the window opens
            this.$toast.info(this.$t('ProductionWindows.Notice.Waiting'))
            this.gatedJobsStore.getWaitingJobs()
            return
          }
          this.serviceInstancesStore.setServiceMarkedForDelete(serviceInstance);
          this.serviceInstancesStore.updateStore()
          this.$toast.info('Service deletion started')
        }).catch(error => {
          this.serviceToDelete = null
          this.offerChangeRequestOrLog(error, {
            action: 'UNDEPLOY',
            title: `Undeploy service instance ${serviceInstance.id}`,
            targetServiceInstanceId: serviceInstance.id,
          })
        })
      },

      offerChangeRequestOrLog (error, draft) {
        if (isChangeRequestRequired(error)) {
          this.changeRequestProposal = { draft, reason: errorMessage(error) }
        } else {
          logRequestError(error)
        }
      },

      onServiceOfferingTextClicked (serviceOfferingId) {
        this.$router.push({ path: `/services/offerings/${serviceOfferingId}` })
      },

      onResourceTextClicked (resourceId) {
        this.selectedResource = this.resourceById(resourceId)
      },

      onServiceInstanceVersionChangedClicked(serviceInstance, availableUpdate) {
        this.serviceVersionChange.dialog = true
        this.serviceVersionChange.serviceInstance = serviceInstance
        this.serviceVersionChange.targetServiceVersion = availableUpdate
        this.serviceVersionChange.dependencyWarnings = []
        versionChangeDependencyWarnings(ServiceManagementClient.serviceInstancesApi, serviceInstance.id,
            availableUpdate.serviceOfferingVersionId).then(warnings => {
          if (this.serviceVersionChange.targetServiceVersion === availableUpdate) {
            this.serviceVersionChange.dependencyWarnings = warnings
          }
        })
      },

      onServiceInstanceVersionChangedConfirmed() {
        const serviceInstance = this.serviceVersionChange.serviceInstance
        const target = this.serviceVersionChange.targetServiceVersion
        this.serviceVersionChange.dialog = false
        ServiceManagementClient.serviceInstancesApi.updateServiceInstanceToVersion(
            serviceInstance.id,
            target.serviceOfferingVersionId
        ).then(response => {
          if (isWaitingForProductionWindow(response)) {
            this.$toast.info(this.$t('ProductionWindows.Notice.Waiting'))
            this.gatedJobsStore.getWaitingJobs()
          } else {
            this.$toast.info('Version change started')
          }
        }).catch(error => this.offerChangeRequestOrLog(error, {
          action: 'UPDATE',
          title: `Update service instance ${serviceInstance.id} to version ${target.version}`,
          targetServiceInstanceId: serviceInstance.id,
          toVersionId: target.serviceOfferingVersionId,
        }))
      },

      onServiceInstanceClicked (event, serviceInstance) {
        this.$emit('service-instance-clicked', serviceInstance.item)
      },

      onGroupByServiceInstanceGroupsClicked () {
        this.rebuildGroupedServices()
      },

      rowClass (item) {
        return {
          class: {
            'text-grey text--lighten-1 row-pointer': item.markedForDelete,
            'row-pointer': item.markedForDelete
          }
        };
      },

    },
  }

</script>

<style scoped>
.row-pointer  {
  cursor: pointer;
}

span:hover {
  color: #00a0e3;
}

a { text-decoration: none; }
a:hover {
  color: #00a0e3;
}
</style>
