<template>
  <base-material-card :title="$t('catalog.instances')">
    <template
      v-if="instances.length > SHOWN"
      #after-heading
    >
      <span class="text-muted">{{ $t('catalog.shownOf', {shown: SHOWN, total: instances.length}) }}</span>
    </template>
    <p
      v-if="instances.length === 0"
      class="text-muted mb-0"
    >
      {{ $t('catalog.noInstances') }}
    </p>
    <v-list
      v-else
      class="mx-n4 my-n3 bg-transparent"
    >
      <v-list-item
        v-for="instance in instances.slice(0, SHOWN)"
        :key="instance.id"
        prepend-icon="mdi-application-outline"
        :title="targetName(instance)"
        :subtitle="versionName(instance)"
      />
    </v-list>
    <template
      v-if="instances.length > 0"
      #actions
    >
      <v-btn to="/services/instances">
        {{ $t('catalog.allInstances') }}
      </v-btn>
    </template>
  </base-material-card>
</template>

<script setup lang="ts">
/** Where the offering runs already. */
import {computed} from 'vue';
import type {ServiceInstance, ServiceOfferingDTOApi} from '@/api/service-management/client';
import {useDeviceNamesStore} from '@/stores/deviceNamesStore';
import {useResourceClustersStore} from '@/stores/resourceClustersStore';
import {useServiceInstancesStore} from '@/stores/serviceInstancesStore';

const SHOWN = 8;
const props = defineProps<{serviceOffering: ServiceOfferingDTOApi}>();

const store = useServiceInstancesStore();
const clusters = useResourceClustersStore();
const names = useDeviceNamesStore();
const instances = computed(() => store.services.filter(service => service.serviceOfferingId === props.serviceOffering.id));

const targetName = ({resourceId}: ServiceInstance) =>
  clusters.clusterById(resourceId)?.name ?? names.nameOf(resourceId) ?? resourceId;
const versionName = ({serviceOfferingVersionId}: ServiceInstance) =>
  props.serviceOffering.versions?.find(version => version.id === serviceOfferingVersionId)?.version;

store.getServices();
</script>
