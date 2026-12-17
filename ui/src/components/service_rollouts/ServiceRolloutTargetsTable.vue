<script setup lang="ts">
import {computed} from "vue";
import {useI18n} from "vue-i18n";
import {storeToRefs} from "pinia";
import type {ServiceRolloutTarget} from "@/api/service-management/client";
import {rolloutStateColor} from "@/components/service_rollouts/serviceRollouts";
import {useResourceDevicesStore} from "@/stores/resourceDevicesStore";
import {useResourceClustersStore} from "@/stores/resourceClustersStore";

/** Targets of a rollout (preview or running): instance, resource, version change, state and message. */
const props = defineProps<{
  targets: ServiceRolloutTarget[];
}>();

const {t} = useI18n();
const {resourceById} = storeToRefs(useResourceDevicesStore());
const {clusterById} = storeToRefs(useResourceClustersStore());

const headers = computed(() => [
  {title: t('ServiceRollouts.headers.instance'), key: 'serviceInstanceId'},
  {title: t('ServiceRollouts.headers.resource'), key: 'resourceId'},
  {title: t('ServiceRollouts.headers.version'), key: 'version', sortable: false},
  {title: t('ServiceRollouts.headers.state'), key: 'state'},
  {title: t('ServiceRollouts.headers.message'), key: 'message', sortable: false},
]);

function resourceName(resourceId?: string): string {
  if (!resourceId) {
    return '-';
  }
  return resourceById.value(resourceId)?.hostname ?? clusterById.value(resourceId)?.name ?? resourceId.substring(0, 8);
}
</script>

<template>
  <v-data-table
    :headers="headers"
    :items="props.targets"
    item-value="id"
    density="compact"
    :items-per-page="25"
  >
    <template #item.serviceInstanceId="{ item }">
      <span :title="item.serviceInstanceId">{{ item.serviceInstanceId?.substring(0, 8) }}</span>
    </template>
    <template #item.resourceId="{ item }">
      {{ resourceName(item.resourceId ?? undefined) }}
    </template>
    <template #item.version="{ item }">
      {{ item.fromVersion ?? '?' }}
      <v-icon
        icon="mdi-arrow-right"
        size="small"
      />
      {{ item.toVersion ?? '?' }}
    </template>
    <template #item.state="{ item }">
      <v-chip
        :color="rolloutStateColor(item.state)"
        size="small"
        label
      >
        {{ item.state }}
      </v-chip>
    </template>
    <template #item.message="{ item }">
      <span class="text-caption">{{ item.message }}</span>
      <router-link
        v-if="item.ansibleJobId"
        :to="`/jobs/${item.ansibleJobId}`"
        class="ml-2 text-caption"
      >
        {{ t('ServiceRollouts.job') }}
      </router-link>
    </template>
  </v-data-table>
</template>
