<template>
  <base-empty-state
    v-if="services.length === 0"
    icon="mdi-apps"
    :title="$t('devices.noServices')"
    :text="$t('devices.noServicesText')"
  >
    <v-btn
      color="primary"
      prepend-icon="mdi-storefront-outline"
      to="/services/offerings"
    >
      {{ $t('devices.openCatalog') }}
    </v-btn>
  </base-empty-state>
  <v-list v-else>
    <v-list-item
      v-for="service in services"
      :key="service.id"
      prepend-icon="mdi-apps"
      :to="{path: '/services/instances', query: {service: service.id}}"
      :title="serviceName(service)"
      :subtitle="service.ports?.length ? `:${service.ports.join(', :')}` : undefined"
    />
  </v-list>
</template>

<script setup lang="ts">
import {computed} from 'vue';
import {useServiceName} from '@/components/services/useServiceName';
import {useServiceInstancesStore} from '@/stores/serviceInstancesStore';

const props = defineProps<{resourceId: string}>();
const serviceInstancesStore = useServiceInstancesStore();
const serviceName = useServiceName();
const services = computed(() => serviceInstancesStore.services.filter(({resourceId}) => resourceId === props.resourceId));
</script>
