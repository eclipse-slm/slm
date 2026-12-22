<script setup>
import { ref, computed, onMounted } from 'vue';
import {useRoute, useRouter} from 'vue-router';
import ApiState from '@/api/apiState';
import logRequestError from '@/api/restApiHelper';
import ProgressCircular from "@/components/base/ProgressCircular.vue";
import { Field, Form as ValidationForm } from "vee-validate";
import { useResourceDevicesStore } from "@/stores/resourceDevicesStore";
import { useResourceClustersStore } from "@/stores/resourceClustersStore";
import { storeToRefs } from "pinia";
import ServiceManagementClient from "@/api/service-management/service-management-client";
import * as yup from "yup";
import ServiceOptionValue from "@/components/service_offerings/ServiceOptionValue.vue";
import {useToast} from "@/utils/toast";
import {useI18n} from "vue-i18n";
import {isWaitingForProductionWindow} from "@/utils/gatedJob";
import ChangeRequestProposalDialog from "@/components/change_requests/ChangeRequestProposalDialog.vue";
import {errorMessage, isChangeRequestRequired} from "@/utils/changeRequests";
import OwnerGroupSelect from "@/components/user/OwnerGroupSelect.vue";
import {useUserStore} from "@/stores/userStore";

const route = useRoute();
const required = yup.string().required();
const $toast = useToast();
const {t} = useI18n();
const resourceDevicesStore = useResourceDevicesStore();
const resourceClustersStore = useResourceClustersStore();
const { resourceById } = storeToRefs(resourceDevicesStore);
const { clusterById } = storeToRefs(resourceClustersStore);

const userStore = useUserStore();
const selectedResourceId = ref('');
// undefined: the personal group (the instance belongs to the user)
const ownerGroup = ref(undefined);
const orderButtonPressed = ref(false);
const serviceOfferingVersion = ref(null);
const matchingResources = ref([]);
const showProgressCircular = ref(false);
// Computed properties
const resources = computed(() => resourceDevicesStore.resources);
const clusters = computed(() => resourceClustersStore.clusters);
const totalResourcesCount = computed(() => resources.value?.length + clusters.value?.length);
const serviceOfferingId = computed(() => route.params.serviceOfferingId);
const serviceOfferingVersionId = computed(() => route.params.serviceOfferingVersionId);
// Api State
const apiState = ref({
  serviceOfferingVersion: ApiState.INIT,
  matchingResources: ApiState.INIT,
});
const apiStateLoaded = computed(() => apiState.value.serviceOfferingVersion === ApiState.LOADED && apiState.value.matchingResources === ApiState.LOADED);
const apiStateLoading = computed(() => apiState.value.serviceOfferingVersion === ApiState.LOADING || apiState.value.matchingResources === ApiState.LOADING);
const apiStateError = computed(() => apiState.value.serviceOfferingVersion === ApiState.ERROR || apiState.value.matchingResources === ApiState.ERROR);


const router = useRouter();

// set when change control rejects the deployment: offers to submit it as a change request
const changeRequestProposal = ref(null);

const order = () => {
  if (orderButtonPressed.value) {
    return;
  } else {
    orderButtonPressed.value = true;
  }

  const serviceOptionValues = [];
  serviceOfferingVersion.value.serviceOptionCategories.forEach(function (serviceOptionCategory) {
    serviceOptionCategory.serviceOptions.forEach(function (serviceOption) {
      serviceOptionValues.push({
        serviceOptionId: (serviceOption.relation === '' ? serviceOption.key : serviceOption.relation + '|' + serviceOption.key),
        value: serviceOption.defaultValue,
      });
    });
  });

  const serviceOfferingVersionOrder = {
    serviceOptionValues: serviceOptionValues,
    deploymentCapabilityServiceId: matchingResources.value.find(obj => obj.resourceId === selectedResourceId.value).capabilityServiceId,
    // only a shared group is sent; without it the instance belongs to the user
    ownerGroup: ownerGroup.value && ownerGroup.value !== userStore.fullPathUserGroupId ? ownerGroup.value : undefined,
  };

  showProgressCircular.value = true;
  ServiceManagementClient.serviceOfferingVersionsApi.orderServiceOfferingVersionById(
      serviceOfferingId.value,
      serviceOfferingVersionId.value,
      serviceOfferingVersionOrder
  ).then(response => {
    if (isWaitingForProductionWindow(response)) {
      $toast.info(t('ProductionWindows.Notice.Waiting'));
    } else {
      $toast.info('Service deployment started');
    }
    router.push({ path: '/services/instances' });
    orderButtonPressed.value = false;
    showProgressCircular.value = false;
  }).catch(error => {
    orderButtonPressed.value = false;
    showProgressCircular.value = false;
    if (isChangeRequestRequired(error)) {
      changeRequestProposal.value = {
        reason: errorMessage(error),
        draft: {
          action: 'DEPLOY',
          title: `Deploy ${serviceOfferingVersion.value.version ?? 'version'} on resource ${selectedResourceId.value}`,
          serviceOfferingId: serviceOfferingId.value,
          toVersionId: serviceOfferingVersionId.value,
          targetResourceId: selectedResourceId.value,
          deploymentCapabilityServiceId: serviceOfferingVersionOrder.deploymentCapabilityServiceId,
          serviceOptionValues: serviceOptionValues,
        },
      };
      return;
    }
    $toast.error('Service deployment request failed. See log for more information.');
    logRequestError(error);
    showProgressCircular.value = false;
  });
};

const onCancelButtonClicked = () => {
  router.push({ path: '/services/offerings' });
};

onMounted(() => {
  ServiceManagementClient.serviceOfferingVersionsApi.getServiceOfferingVersionById(serviceOfferingId.value, serviceOfferingVersionId.value).then(response => {
    serviceOfferingVersion.value = response.data;
    apiState.value.serviceOfferingVersion = ApiState.LOADED;
  }).catch(logRequestError);

  ServiceManagementClient.serviceOfferingVersionsApi.getResourcesMatchingServiceRequirements(serviceOfferingId.value, serviceOfferingVersionId.value)
      .then((response) => {
        matchingResources.value = [];
        apiState.value.matchingResources = ApiState.LOADED;

        if (response.data.length > 0) {
          const matchingNodeResources = response.data.filter(matchingResource => !matchingResource.isCluster);
          matchingResources.value.push(...matchingNodeResources);

          const matchingClusterResources = response.data.filter(matchingResource => matchingResource.isCluster);
          matchingResources.value.push(...matchingClusterResources);

          selectedResourceId.value = matchingResources.value.filter(obj => obj.hasOwnProperty('resourceId'))[0].resourceId;
        }
      }).catch(logRequestError);
});
</script>

<template>
  <v-container fluid>
    <div v-if="apiStateLoading">
      <progress-circular />
    </div>

    <div v-if="apiStateError">
      Error
    </div>

    <v-container
      v-if="apiStateLoaded"
      class="mx-auto"
    >
      <ValidationForm
        ref="observer"
        v-slot="{ meta, handleSubmit, validate }"
      >
        <base-material-card color="secondary">
          <template #heading>
            Deployment Resource
          </template>

          <v-card-text v-if="apiState['matchingResources'] === 2">
            <progress-circular />
          </v-card-text>
          <v-card-text v-else-if="matchingResources?.length > 0">
            <v-container>
              <v-row>
                <v-col>
                  <span>Found '<strong>{{ matchingResources.length }}</strong>' suitable target resources, from '<strong>{{ totalResourcesCount }}</strong>' available resources</span>

                  <v-tooltip
                    location="bottom"
                  >
                    <template #activator="{ props }">
                      <v-icon
                        class="mx-3"
                        color="primary"
                        theme="dark"
                        v-bind="props"
                      >
                        mdi-information
                      </v-icon>
                    </template>
                    <span>{{ resources?.length }} host(s), {{ clusters?.length }} cluster(s)</span>
                  </v-tooltip>
                </v-col>
              </v-row>
              <v-row>
                <v-col>
                  <Field
                    v-slot="{ field, errors }"
                    v-model="selectedResourceId"
                    name="resource id"
                    :rules="required"
                  >
                    <v-select
                      v-bind="field"
                      v-model="selectedResourceId"
                      :items="matchingResources"
                      item-value="resourceId"
                      hint="Select resource for service deployment"
                      persistent-hint
                      required
                    >
                      <template #selection="{ item, props }">
                        <v-list-item-title v-bind="props">
                          <div v-if="item.isCluster">
                            Cluster <strong>{{ clusterById(item.resourceId).metaData.cluster_user }} @ {{ clusterById(item.resourceId).metaData.cluster_name }}</strong>
                            {{ ` | ${clusterById(item.resourceId).clusterType} ${clusterById(item.resourceId).isManaged? 'managed': 'with '+clusterById(item.resourceId).nodes.length+' nodes' } | ${item.resourceId}` }}
                          </div>
                          <div>
                            <strong>{{ resourceById(item.resourceId).hostname }}</strong>{{ ` | ${resourceById(item.resourceId).ip}` }}
                          </div>
                        </v-list-item-title>
                      </template>
                      <template #item="{ item, props: { onClick } }">
                        <v-list-item @click="onClick">
                          <v-list-item-title>
                            <div v-if="item.isCluster">
                              Cluster <strong>{{ clusterById(item.resourceId).metaData.cluster_user }} @ {{ clusterById(item.resourceId).metaData.cluster_name }}</strong>
                              {{ ` | ${clusterById(item.resourceId).clusterType} ${clusterById(item.resourceId).isManaged? 'managed': 'with '+clusterById(item.resourceId).nodes.length+' nodes' } | ${item.resourceId}` }}
                            </div>
                            <div v-else>
                              <strong>{{ resourceById(item.resourceId).hostname }}</strong>{{ ` | ${resourceById(item.resourceId).ip}` }}
                            </div>
                          </v-list-item-title>
                        </v-list-item>
                      </template>
                    </v-select>
                    <span>{{ errors[0] }}</span>
                  </Field>
                </v-col>
              </v-row>
            </v-container>
          </v-card-text>
          <v-card-text v-else>
            No suitable resources available for this service offering
          </v-card-text>
        </base-material-card>

        <div
          v-if="selectedResourceId"
        >
          <base-material-card
            v-if="userStore.sharedUserGroups.length > 0"
            color="secondary"
          >
            <template #heading>
              <div>Owner</div>
            </template>
            <v-card-text>
              <v-container fluid>
                <OwnerGroupSelect v-model="ownerGroup" />
              </v-container>
            </v-card-text>
          </base-material-card>
          <base-material-card
            v-for="serviceOptionCategory in serviceOfferingVersion.serviceOptionCategories"
            :key="serviceOptionCategory.id"
            color="secondary"
          >
            <template #heading>
              <div>
                {{ serviceOptionCategory.name }}
              </div>
            </template>
            <v-card-text>
              <v-container fluid>
                <v-row
                  v-for="serviceOption in serviceOptionCategory.serviceOptions"
                  :key="serviceOption.key"
                  class="align-center justify-center"
                >
                  <v-col cols="3">
                    {{ serviceOption.name }}
                    <v-tooltip
                      v-if="serviceOption.description != null"
                      location="bottom"
                    >
                      <template #activator="{ props }">
                        <v-icon
                          class="mx-3"
                          color="primary"
                          theme="dark"
                          v-bind="props"
                        >
                          mdi-information
                        </v-icon>
                      </template>
                      <span>{{ serviceOption.description }}</span>
                    </v-tooltip>
                  </v-col>
                  <v-col cols="9">
                    <ServiceOptionValue
                      :service-option="serviceOption"
                      @update:service-option="Object.assign(serviceOption, $event)"
                    />
                  </v-col>
                </v-row>
              </v-container>
            </v-card-text>
          </base-material-card>
        </div>

        <!-- Cancel & Checkout Buttons-->
        <v-row class="mt-12 pt-12 ">
          <v-spacer />
          <v-btn
            variant="elevated"
            class="mr-3"
            @click="onCancelButtonClicked"
          >
            {{ $t('buttons.Cancel') }}
          </v-btn>
          <v-spacer />
          <v-btn
            variant="elevated"
            :color="!meta.valid ? $vuetify.theme.themes.light.colors.disable : $vuetify.theme.themes.light.colors.secondary"
            @click="!meta.valid ? validate() : handleSubmit(order)"
          >
            {{ $t('buttons.Checkout') }}
          </v-btn>
          <v-spacer />
        </v-row>
      </ValidationForm>
    </v-container>

    <progress-circular
      :show-as-overlay="true"
      :overlay="showProgressCircular"
    />

    <ChangeRequestProposalDialog
      :show="changeRequestProposal !== null"
      :draft="changeRequestProposal?.draft"
      :reason="changeRequestProposal?.reason"
      @canceled="changeRequestProposal = null"
      @submitted="changeRequestProposal = null"
    />
  </v-container>
</template>

<style scoped>
</style>