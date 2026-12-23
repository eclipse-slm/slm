<template>
  <dl class="service-facts">
    <dt>{{ $t('services.id') }}</dt>
    <dd class="mono">
      {{ instance.id }}
    </dd>
    <dt>{{ $t('services.offering') }}</dt>
    <dd>
      <router-link
        v-if="offering"
        :to="`/services/offerings/${offering.id}`"
      >
        {{ offering.name }}
      </router-link>
      <template v-else>
        –
      </template>
    </dd>
    <dt>{{ $t('services.version') }}</dt>
    <dd>{{ version || '–' }}</dd>
    <dt>{{ $t('services.column.target') }}</dt>
    <dd><TargetLabel :resource-id="instance.resourceId" /></dd>
    <dt>{{ $t('services.column.ports') }}</dt>
    <dd><ServicePortLinks :instance="instance" /></dd>
    <template v-if="(instance.tags ?? []).length > 0">
      <dt>{{ $t('services.column.tags') }}</dt>
      <dd>
        <v-chip
          v-for="tag in instance.tags"
          :key="tag"
          class="mr-1"
        >
          {{ tag }}
        </v-chip>
      </dd>
    </template>
    <template v-if="(instance.groupIds ?? []).length > 0">
      <dt>{{ $t('services.groups') }}</dt>
      <dd>
        <v-chip
          v-for="groupId in instance.groupIds"
          :key="groupId"
          class="mr-1"
        >
          {{ instancesStore.serviceInstanceGroupById(groupId)?.name ?? groupId }}
        </v-chip>
      </dd>
    </template>
    <template v-if="details">
      <dt>{{ $t('services.created') }}</dt>
      <dd>{{ formatDateTime(details.initialCreation) }}</dd>
      <dt>{{ $t('services.changed') }}</dt>
      <dd>{{ formatDateTime(details.lastUpdate) }}</dd>
    </template>
  </dl>
</template>

<script setup lang="ts">
import {computed} from "vue";
import type {ServiceInstance, ServiceInstanceDetails} from "@/api/service-management/client";
import ServicePortLinks from "@/components/services/ServicePortLinks.vue";
import TargetLabel from "@/components/services/TargetLabel.vue";
import {offeringVersion} from "@/components/services/serviceInstances";
import {useServiceInstancesStore} from "@/stores/serviceInstancesStore";
import {useServiceOfferingsStore} from "@/stores/serviceOfferingsStore";
import {formatDateTime} from "@/utils/dateUtils";

/** Overview of a service, in the preview and on its page; with the details also when it was created and changed. */
const props = defineProps<{ instance: ServiceInstance, details?: ServiceInstanceDetails | null }>();

const instancesStore = useServiceInstancesStore();
const offeringsStore = useServiceOfferingsStore();
const offering = computed(() => offeringsStore.serviceOfferingById(props.instance.serviceOfferingId));
const version = computed(() => offeringVersion(offering.value, props.instance.serviceOfferingVersionId)?.version);
</script>

<style lang="scss">
.service-facts {
  display: grid;
  grid-template-columns: minmax(90px, max-content) minmax(0, 1fr);
  gap: 10px 24px;
  margin: 0;

  dt { color: rgb(var(--v-theme-muted)); }
  dd { margin: 0; overflow-wrap: anywhere; }
}
</style>
