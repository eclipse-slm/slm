<template>
  <v-dialog
    :model-value="showDialog"
    width="560"
    @update:model-value="value => { if (!value) emit('canceled') }"
  >
    <v-card
      v-if="cluster"
      class="pa-6"
    >
      <h2>{{ $t('devices.clusters.delete') }}</h2>
      <div class="slm-bulk-form">
        <v-alert
          v-if="services.length > 0"
          type="error"
        >
          {{ $t('devices.clusters.deleteBlocked', {name: cluster.name, count: $n(services.length)}, services.length) }}
          <ul class="ml-5 mt-2">
            <li
              v-for="service in services"
              :key="service.id"
            >
              {{ offeringText(service) }}
              <small>{{ service.id }}</small>
            </li>
          </ul>
        </v-alert>
        <template v-else>
          <p>{{ $t('devices.clusters.deleteText', {name: cluster.name, type: cluster.clusterType}) }}</p>
          <template v-if="cluster.status === 'FAILED'">
            <v-checkbox
              v-model="force"
              color="error"
              density="compact"
              hide-details
              :label="$t('devices.clusters.force')"
            />
            <v-alert
              v-if="force"
              type="warning"
            >
              {{ $t('devices.clusters.forceText') }}
            </v-alert>
          </template>
        </template>
      </div>
      <div class="slm-dialog-actions">
        <v-btn @click="emit('canceled')">
          {{ $t('devices.cancel') }}
        </v-btn>
        <v-btn
          color="error"
          :disabled="services.length > 0"
          @click="deleteCluster"
        >
          {{ $t('devices.delete') }}
        </v-btn>
      </div>
    </v-card>
  </v-dialog>
</template>

<script setup lang="ts">
import {computed, ref, watch} from 'vue';
import ResourceManagementClient from '@/api/resource-management/resource-management-client';
import logRequestError from '@/api/restApiHelper';
import {useGatedResourceJobsStore} from '@/stores/gatedResourceJobsStore';
import {useResourceClustersStore} from '@/stores/resourceClustersStore';
import {useServiceInstancesStore} from '@/stores/serviceInstancesStore';
import {useServiceOfferingsStore} from '@/stores/serviceOfferingsStore';

interface Cluster {id: string, name: string, clusterType: string, status: string}
interface ServiceInstance {id: string, resourceId: string, serviceOfferingId: string, metaData?: Record<string, string>}
interface Offering {name: string, versions?: {id: string, version: string}[]}

const props = defineProps<{showDialog: boolean, cluster: Cluster | null}>();
const emit = defineEmits<{canceled: [], confirmed: []}>();

const serviceInstancesStore = useServiceInstancesStore();
const serviceOfferingsStore = useServiceOfferingsStore();
const force = ref(false);
const services = computed<ServiceInstance[]>(() => serviceInstancesStore.services.filter((service: ServiceInstance) => service.resourceId === props.cluster?.id));

function offeringText(service: ServiceInstance) {
  const offering: Offering | undefined = serviceOfferingsStore.serviceOfferingById(service.serviceOfferingId);
  const version = offering?.versions?.find(({id}) => id === service.metaData?.service_offering_version_id)?.version;
  return [offering?.name, version].filter(Boolean).join(' ');
}

watch(() => props.showDialog, () => {
  force.value = false;
});

function deleteCluster() {
  ResourceManagementClient.clusterApi
    .deleteClusterResource(props.cluster!.id, force.value && props.cluster!.status === 'FAILED')
    .then(response => {
      useGatedResourceJobsStore().noticeIfWaiting(response);
      return useResourceClustersStore().getCluster();
    }).catch(logRequestError);
  emit('confirmed');
}
</script>
