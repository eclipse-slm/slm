<template>
  <v-dialog
    v-model="showDialog"
    @click:outside="onCloseButtonClicked"
  >
    <template #default="{}">
      <v-card v-if="showDialog">
        <v-toolbar
          color="primary"
          theme="dark"
        >
          {{ getServiceOfferingText(serviceInstance) }} | Service Instance {{ serviceInstance.id }}
        </v-toolbar>
        <v-card-text>
          <div
            v-if="apiStateLoading"
            class="fill-height ma-0"
            align="center"
            justify="center"
          >
            <progress-circular />
          </div>

          <div
            v-else-if="apiStateError"
            class="mt-8"
          >
            Error loading service details
            <!-- the log is independent of the details, e.g. of a device that is gone: it matters most then -->
            <v-list class="mt-4">
              <v-list-group value="ChangeLog">
                <template #activator="{ props }">
                  <v-list-item
                    v-bind="props"
                    prepend-icon="mdi-link-variant"
                    title="Change Log"
                  />
                </template>
                <ServiceInstanceChangeLog :service-instance-id="serviceInstance.id" />
              </v-list-group>
            </v-list>
          </div>

          <v-list
            v-if="apiStateLoaded"
            :opened="['Common']"
          >
            <v-list-group
              :model-value="true"
              value="Common"
            >
              <template #activator="{props}">
                <v-list-item
                  v-bind="props"
                  prepend-icon="mdi-information"
                  title="Common"
                />
              </template>
              <v-table>
                <tbody>
                  <tr>
                    <th>{{ 'Id' }}</th>
                    <td colspan="3">
                      {{ serviceInstance.id }}
                    </td>
                  </tr>
                  <tr>
                    <th>{{ 'Service Offering' }}</th>
                    <td colspan="3">
                      <a @click="$router.push({ path: `/services/offerings/${serviceInstance.serviceOfferingId}` })">
                        {{ serviceOfferingById(serviceInstance.serviceOfferingId).name }}
                      </a>
                    </td>
                  </tr>
                  <tr>
                    <th>{{ 'Version' }}</th>
                    <td colspan="3">
                      {{ serviceOfferingById(serviceInstance.serviceOfferingId).versions.find(version => version.id === serviceInstance.serviceOfferingVersionId)?.version }}
                    </td>
                  </tr>
                  <tr>
                    <th>{{ 'Tags' }}</th>
                    <td colspan="3">
                      <v-chip
                        v-for="tag in serviceInstance.tags"
                        :key="tag"
                      >
                        {{ tag }}
                      </v-chip>
                    </td>
                  </tr>
                  <tr>
                    <th>{{ 'Groups' }}</th>
                    <td colspan="3">
                      <v-chip
                        v-for="groupId in serviceInstance.groupIds"
                        :key="groupId"
                      >
                        {{ serviceInstanceGroupById(groupId).name }}
                      </v-chip>
                    </td>
                  </tr>
                  <tr>
                    <th>{{ 'Created' }}</th>
                    <td colspan="3">
                      {{ moment(String(serviceInstanceDetails.initialCreation)).format('DD.MM.YYYY - hh:mm') }}
                    </td>
                  </tr>
                  <tr>
                    <th>{{ 'Last Update' }}</th>
                    <td colspan="3">
                      {{ moment(String(serviceInstanceDetails.lastUpdate)).format('DD.MM.YYYY - hh:mm') }}
                    </td>
                  </tr>
                  <tr>
                    <th>{{ 'Resource' }}</th>
                    <td colspan="3">
                      <a
                        v-if="resourceById(serviceInstance.resourceId) !== undefined"
                        @click="selectedResource = resourceById(serviceInstance.resourceId)"
                      >
                        {{ resourceById(serviceInstance.resourceId).hostname }}
                      </a>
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
                    </td>
                  </tr>
                  <tr>
                    <th>{{ 'Ports' }}</th>
                    <td colspan="3">
                      <span>
                        <a
                          v-for="portLink in getPortLinks(serviceInstance)"
                          :key="portLink.text"
                          :href="portLink.link"
                          target="_blank"
                          rel="noreferrer noopener"
                        >
                          {{ portLink.text }}
                        </a>
                      </span>
                    </td>
                  </tr>
                </tbody>
              </v-table>
            </v-list-group>
            <v-list-group value="Access">
              <template #activator="{props}">
                <v-list-item
                  v-bind="props"
                  prepend-icon="mdi-account-key"
                  title="Access"
                />
              </template>
              <service-instance-access :service-instance-id="serviceInstance.id" />
            </v-list-group>
            <v-list-group value="Service Options">
              <template #activator="{props}">
                <v-list-item
                  v-bind="props"
                  prepend-icon="mdi-adjust"
                  title="Service Options"
                />
              </template>
              <v-table
                v-if="serviceInstanceDetails.serviceOptions.length>0"
                fixed-header
              >
                <template #default>
                  <thead>
                    <tr>
                      <th class="text-left">
                        Name
                      </th>
                      <th class="text-left">
                        Value
                      </th>
                    </tr>
                  </thead>
                  <tbody>
                    <tr
                      v-for="serviceOption in serviceInstanceDetails.serviceOptions"
                      :key="serviceOption.relation + '|' + serviceOption.key"
                    >
                      <td>
                        <v-tooltip
                          v-if="serviceOption.description != null"
                          location="bottom"
                        >
                          <template #activator="{ props }">
                            <div
                              v-bind="props"
                            >
                              {{ serviceOption.name }}
                            </div>
                          </template>
                          <span>{{ serviceOption.description }}</span>
                        </v-tooltip>
                      </td>
                      <td>
                        <div v-if="serviceOption.valueType === 'PASSWORD'">
                          •••••••••••••
                        </div>
                        <div v-else-if="serviceOption.valueType === 'AAS_SM_TEMPLATE'">
                          <a
                            :href="aasGuiUrls[serviceOption.relation + '|' + serviceOption.key].url"
                            target="_blank"
                          >
                            {{ aasGuiUrls[serviceOption.relation + '|' + serviceOption.key].name }}
                            <v-icon>mdi-open-in-new</v-icon>
                          </a>
                        </div>
                        <a
                          v-else-if="serviceOption.currentValue instanceof String ? serviceOption.currentValue.startsWith('http') : false"
                          :href="serviceOption.currentValue"
                          target="_blank"
                        >
                          {{ serviceOption.currentValue }}
                        </a>
                        <div v-else>
                          {{ serviceOption.currentValue }}
                        </div>
                      </td>
                    </tr>
                  </tbody>
                </template>
              </v-table>
              <no-item-available-note
                v-else
                item="Service Options"
              />
            </v-list-group>
            <v-list-group>
              <template #activator="{ props }">
                <v-list-item
                  v-bind="props"
                  prepend-icon="mdi-source-branch"
                  title="Version History"
                />
              </template>
              <v-table fixed-header>
                <thead>
                  <tr>
                    <th class="text-left">
                      Time
                    </th>
                    <th class="text-left">
                      Action
                    </th>
                    <th class="text-left">
                      Version
                    </th>
                    <th class="text-left">
                      Result
                    </th>
                    <th class="text-left">
                      Check
                    </th>
                    <th class="text-left">
                      Reason
                    </th>
                  </tr>
                </thead>
                <tbody>
                  <tr
                    v-for="entry in history"
                    :key="entry.orderId"
                  >
                    <td>{{ moment(String(entry.timestamp)).format('DD.MM.YYYY - HH:mm') }}</td>
                    <td>{{ entry.type ?? '-' }}</td>
                    <td>
                      {{ entry.version ?? 'unknown' }}
                      <v-chip
                        v-if="entry.current"
                        size="x-small"
                        color="success"
                      >
                        current
                      </v-chip>
                    </td>
                    <td>{{ entry.result }}</td>
                    <td>{{ entry.verificationState ?? '-' }}</td>
                    <td>{{ entry.reason }}</td>
                  </tr>
                </tbody>
              </v-table>
              <v-btn
                class="ma-2"
                prepend-icon="mdi-undo"
                :disabled="!rollbackAvailable"
                @click="onRollbackClicked"
              >
                Roll back to previous version
              </v-btn>
            </v-list-group>
            <v-list-group value="ChangeLog">
              <template #activator="{ props }">
                <v-list-item
                  v-bind="props"
                  prepend-icon="mdi-link-variant"
                  title="Change Log"
                />
              </template>
              <ServiceInstanceChangeLog :service-instance-id="serviceInstance.id" />
            </v-list-group>
            <v-list-group>
              <template #activator="{ props }">
                <v-list-item
                  v-bind="props"
                  prepend-icon="mdi-history"
                  title="Order History"
                />
              </template>
              <v-table fixed-header>
                <template #default>
                  <thead>
                    <tr>
                      <th class="text-left">
                        Created
                      </th>
                      <th class="text-left">
                        Order Id
                      </th>
                      <th class="text-left">
                        Result
                      </th>
                    </tr>
                  </thead>
                  <tbody>
                    <tr
                      v-for="order in serviceInstanceDetails.orderHistory"
                      :key="order.id"
                    >
                      <td>{{ moment(String(order.created)).format('DD.MM.YYYY - hh:mm') }}</td>
                      <td>{{ order.id }}</td>
                      <td>{{ order.serviceOrderResult }}</td>
                    </tr>
                  </tbody>
                </template>
              </v-table>
            </v-list-group>
          </v-list>

          <v-dialog
            v-model="rollbackDialog"
            max-width="500"
          >
            <v-card>
              <v-card-title>Roll back service?</v-card-title>
              <v-card-text>
                The service is rolled back to version {{ previousVersionText }}.
                <v-alert
                  v-if="rollbackDependencyWarnings.length > 0"
                  class="mt-4"
                  type="warning"
                  variant="tonal"
                  density="compact"
                  title="Dependencies between service offerings"
                >
                  <div
                    v-for="warning in rollbackDependencyWarnings"
                    :key="warning"
                  >
                    {{ warning }}
                  </div>
                </v-alert>
              </v-card-text>
              <v-card-actions class="justify-end">
                <v-btn
                  variant="text"
                  @click="rollbackDialog = false"
                >
                  Cancel
                </v-btn>
                <v-btn
                  color="primary"
                  variant="text"
                  @click="onRollbackConfirmed"
                >
                  Roll back
                </v-btn>
              </v-card-actions>
            </v-card>
          </v-dialog>

          <v-card-actions class="justify-end">
            <v-btn
              variant="text"
              @click="onCloseButtonClicked"
            >
              Close
            </v-btn>
          </v-card-actions>
        </v-card-text>
      </v-card>

      <DeviceInfoView
        :resource="selectedResource"
        @closed="selectedResource = null"
      />
    </template>
  </v-dialog>
</template>

<script>

import {serviceInstanceMixin} from "@/components/services/serviceInstanceMixin";
import DeviceInfoView from '@/components/resources/deviceinfo/DeviceInfoView.vue'
import ApiState from "@/api/apiState";
import ProgressCircular from "@/components/base/ProgressCircular.vue";
import NoItemAvailableNote from "@/components/base/NoItemAvailableNote.vue";
import {useServiceInstancesStore} from "@/stores/serviceInstancesStore";
import {useServiceOfferingsStore} from "@/stores/serviceOfferingsStore";
import {useResourceDevicesStore} from "@/stores/resourceDevicesStore";
import {useResourceClustersStore} from "@/stores/resourceClustersStore";
import {storeToRefs} from "pinia";
import ResourceManagementClient from "@/api/resource-management/resource-management-client";
import logRequestError from "@/api/restApiHelper";
import ServiceManagementClient from "@/api/service-management/service-management-client";
import {useEnvStore} from "@/stores/environmentStore";
import {encodeAasId} from "@/utils/aasId";
import {isWaitingForProductionWindow} from "@/utils/gatedJob";
import {versionChangeDependencyWarnings} from "@/utils/offeringDependencies";
import {useGatedJobsStore} from "@/stores/gatedJobsStore";
import ServiceInstanceAccess from "@/components/services/dialog/ServiceInstanceAccess.vue";
import ServiceInstanceChangeLog from "@/components/services/dialog/ServiceInstanceChangeLog.vue";

export default {
    name: 'ServiceInstanceDetailsDialog',
    components: {NoItemAvailableNote, ProgressCircular, DeviceInfoView, ServiceInstanceAccess, ServiceInstanceChangeLog },
    mixins: [ serviceInstanceMixin ],
    props: {
      serviceInstance: {
        type: Object,
        default: null
      }
    },
    emits: ['closed'],
    setup(){
      const envStore = useEnvStore();
      const serviceInstancesStore = useServiceInstancesStore();
      const serviceOfferingsStore = useServiceOfferingsStore();
      const resourceDevicesStore = useResourceDevicesStore();
      const {serviceInstanceGroupById} = storeToRefs(serviceInstancesStore)
      const {serviceOfferingById} = storeToRefs(serviceOfferingsStore)
      const {resourceById} = storeToRefs(resourceDevicesStore)
      const {clusterById} = storeToRefs(useResourceClustersStore())
      return {envStore, serviceInstancesStore, resourceDevicesStore, serviceOfferingById, serviceInstanceGroupById, resourceById, clusterById};
    },
    data () {
      return {
        selectedResource: null,
        apiState: ApiState.INIT,
        serviceInstanceDetails: null,
        aasGuiUrls: {},
        history: [],
        rollbackDialog: false,
        rollbackDependencyWarnings: []
      }
    },
    computed: {
      app() {
        return app
      },
      showDialog () {
        return this.serviceInstance !== null
      },
      previousEntry () {
        return this.history.find(e => e.rollbackTarget)
      },
      rollbackAvailable () {
        return this.previousEntry !== undefined
      },
      previousVersionText () {
        return this.previousEntry?.version ?? ''
      },
      apiStateLoaded () {
        return (this.apiState === ApiState.LOADED || this.apiState === ApiState.UPDATING)
      },
      apiStateLoading () {
        return this.apiState === ApiState.LOADING || this.apiState === ApiState.INIT
      },
      apiStateError () {
        return this.apiState === ApiState.ERROR
      },
    },
    watch: {
      serviceInstance: {
        immediate: true,
        handler (val) {
          if (val != null) {
            this.loadHistory()
            ServiceManagementClient.serviceInstancesApi.getServiceInstanceDetails(this.serviceInstance.id).then(response => {
              this.serviceInstanceDetails = response.data
              this.apiState = ApiState.LOADED

              response.data.serviceOptions.forEach(serviceOption => {
                if (serviceOption.valueType === "AAS_SM_TEMPLATE") {
                  ResourceManagementClient.submodelTemplatesRestControllerApi.getSubmodelTemplateInstancesBySemanticId(encodeAasId(serviceOption.defaultValue), serviceOption.currentValue)
                      .then(res => {
                        const response = res.data;
                    const aasGuiBaseUrl = this.envStore.basyxAasGuiUrl
                    const smEndpoint = response[0].smEndpoint
                    const aasGuiUrl = `${aasGuiBaseUrl}/?aas=${smEndpoint.replace('aas/submodels', 'aas&path=submodels')}`
                    console.log(response)
                    this.aasGuiUrls[serviceOption.relation + '|' + serviceOption.key] = {
                      name: response[0].name,
                      url: aasGuiUrl,
                    }
                  }).catch(e => {
                    console.log("test")
                    logRequestError(e)
                    this.apiState = ApiState.ERROR
                  })
                }
              })
            } ).catch(e => {
              logRequestError(e)
              this.apiState = ApiState.ERROR
            })
          }
        }
      }
    },
    methods: {
      loadHistory () {
        ServiceManagementClient.serviceInstancesApi.getHistoryOfServiceInstance(this.serviceInstance.id)
            .then(response => { this.history = response.data })
            .catch(logRequestError)
      },
      onRollbackClicked () {
        this.rollbackDependencyWarnings = []
        this.rollbackDialog = true
        const target = this.previousEntry?.serviceOfferingVersionId
        if (target) {
          versionChangeDependencyWarnings(ServiceManagementClient.serviceInstancesApi, this.serviceInstance.id, target)
              .then(warnings => {
                this.rollbackDependencyWarnings = warnings
              })
        }
      },
      onRollbackConfirmed () {
        this.rollbackDialog = false
        ServiceManagementClient.serviceInstancesApi.rollbackServiceInstance(
            this.serviceInstance.id, this.previousEntry.serviceOfferingVersionId, 'Manual rollback from UI')
            .then(response => {
              if (isWaitingForProductionWindow(response)) {
                this.$toast.info(this.$t('ProductionWindows.Notice.Waiting'))
                useGatedJobsStore().getWaitingJobs()
              } else {
                this.$toast.info('Rollback started')
              }
              this.loadHistory()
            }).catch(logRequestError)
      },
      onCloseButtonClicked () {
        this.$emit('closed')
      },
    },
  }
</script>
