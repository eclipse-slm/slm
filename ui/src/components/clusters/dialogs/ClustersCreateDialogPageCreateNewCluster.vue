<template>
  <v-card>
    <v-form>
      <v-container class="pa-8">
        <v-row>
          <v-icon
            size="large"
            class="mr-7 ml-2"
          >
            mdi-arrow-decision
          </v-icon>
          <v-select
            v-model="selectedClusterCreateOption"
            :items="clusterCreateOptions"
            label="Create Method"
            required
          />
        </v-row>

        <div v-if="selectedClusterCreateOption === 'useExistingResources'">
          <v-row id="resource-create-select-cluster-type">
            <v-icon
              size="large"
              class="mr-7 ml-2"
            >
              mdi-selection-multiple
            </v-icon>
            <v-select
              v-model="selectedClusterType"
              :items="availableClusterTypes"
              item-title="name"
              label="Cluster Type"
              required
              return-object
              @update:model-value="onClusterTypeSelected"
            />
          </v-row>
          <div v-if="selectedClusterType">
            <v-list-subheader class="mt-6">
              Cluster Member:
            </v-list-subheader>
            <v-row
              v-for="clusterMemberType in selectedClusterType.clusterMemberTypes"
              :key="clusterMemberType.name"
              class="resource-create-row-cluster-type-option"
            >
              <v-col>
                <DeviceSelect
                  v-model="clusterMembersByMemberType[clusterMemberType.name]"
                  :label="clusterMemberType.prettyName"
                  multiple
                  :item-disabled="device => device.clusterMember || isUsedInOtherRole(device.id, clusterMemberType.name)"
                  :error-messages="errorMessageByMemberType[clusterMemberType.name]"
                  @update:model-value="limiter"
                />
              </v-col>
            </v-row>
          </div>
        </div>
      </v-container>
    </v-form>

    <v-card-actions>
      <v-btn
        variant="text"
        @click="onBackButtonClicked"
      >
        Back
      </v-btn>
      <v-spacer />
      <v-btn
        variant="text"
        @click="onCancelButtonClicked"
      >
        Cancel
      </v-btn>
      <v-btn
        id="resource-create-button-create-cluster"
        variant="text"
        :disabled="!validInput"
        @click="onCreateButtonClicked"
      >
        Create
      </v-btn>
    </v-card-actions>
  </v-card>
</template>

<script>

import {useGatedResourceJobsStore} from "@/stores/gatedResourceJobsStore";
import ClustersCreateDialogPage from "@/components/clusters/dialogs/ClustersCreateDialogPage";
import {useProviderStore} from "@/stores/providerStore";
import DeviceSelect from "@/components/resources/DeviceSelect.vue";
import {useResourceClustersStore} from "@/stores/resourceClustersStore";
import ResourceManagementClient from "@/api/resource-management/resource-management-client";
import logRequestError from "@/api/restApiHelper";

export default {
    name: 'ClustersCreateDialogPageCreateNewCluster',
    components: {DeviceSelect},
    emits: ['title-changed', 'page-changed', 'canceled', 'confirmed'],
    enums: {
      ClustersCreateDialogPage,
    },
    setup(){
      const providerStore = useProviderStore();
      const resourceClustersStore = useResourceClustersStore();

      return {providerStore, resourceClustersStore};
    },
    data () {
      return {
        selectedClusterCreateOption: 'useExistingResources',
        selectedClusterType: '',
        clusterMembersByMemberType: {},
        errorMessageByMemberType: {},
        minNumberByMemberType: {},
        validInput: false,
      }
    },
    computed: {
      virtualResourceProviders() {
        return this.providerStore.virtualResourceProviders
      },
      availableClusterTypes() {
        return this.resourceClustersStore.availableClusterTypes;
      },
      clusterCreateOptions () {
        const options = [
          {
            title: 'Use existing resources',
            value: 'useExistingResources',
          },
        ]

        if (this.virtualResourceProviders.length !== 0) {
          options.push({
            title: 'Create Members',
            value: 'createVirtualResources',
          })
        }

        return options
      },
    },
    mounted() {
      this.$emit('title-changed', 'Create new cluster')
    },
    methods: {
      onClusterTypeSelected () {
        this.selectedClusterType.clusterMemberTypes.forEach((memberType) => {
          this.minNumberByMemberType[memberType.name] = memberType.minNumber
          this.clusterMembersByMemberType[memberType.name] = []
          this.errorMessageByMemberType[memberType.name] = this.$t('devices.clusters.minimum', {count: memberType.minNumber})
        })
      },
      /** A device can have only one role in the cluster. */
      isUsedInOtherRole (resourceId, memberTypeName) {
        return Object.entries(this.clusterMembersByMemberType)
          .some(([name, members]) => name !== memberTypeName && members.includes(resourceId))
      },
      limiter () {
        this.validInput = true
        for (const clusterMemberType in this.clusterMembersByMemberType) {
          const clusterMemberResourcesOfType = this.clusterMembersByMemberType[clusterMemberType]
          if (clusterMemberResourcesOfType.length < this.minNumberByMemberType[clusterMemberType]) {
            this.errorMessageByMemberType[clusterMemberType] = this.$t('devices.clusters.minimum', {count: this.minNumberByMemberType[clusterMemberType]})
            this.validInput = false
          } else {
            this.errorMessageByMemberType[clusterMemberType] = ''
          }
        }
      },

      clearForm () {
        this.selectedClusterCreateOption = 'useExistingResources'
        this.selectedClusterType = ''
        this.clusterMembersByMemberType = {}
        this.errorMessageByMemberType = {}
        this.minNumberByMemberType = {}
        this.validInput = false
      },
      onBackButtonClicked () {
        this.clearForm()
        this.$emit('page-changed', ClustersCreateDialogPage.START)
      },
      onCancelButtonClicked () {
        this.clearForm()
        this.$emit('canceled')
      },
      onCreateButtonClicked () {
        const clusterMembers = {}
        for (const clusterMemberType in this.clusterMembersByMemberType) {
          this.clusterMembersByMemberType[clusterMemberType].forEach(clusterMember => {
            clusterMembers[clusterMember] = clusterMemberType
          })
        }

        ResourceManagementClient.clusterApi.createClusterResource({
          clusterTypeId: this.selectedClusterType.id,
          skipInstall: false,
          clusterMembers: clusterMembers,
          configParameterValues: {}
        }).then(response => useGatedResourceJobsStore().noticeIfWaiting(response)).catch(logRequestError)
        this.clearForm()
        this.$emit('confirmed')
      },
    },
  }
</script>
