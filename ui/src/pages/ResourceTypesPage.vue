<template>
  <base-page-header
    :title="$t('devices.types.title')"
    :text="$t('devices.types.text')"
  />

  <v-alert
    v-if="failed"
    type="error"
  >
    {{ $t('devices.loadFailed') }}
    <template #append>
      <v-btn @click="load">
        {{ $t('devices.retry') }}
      </v-btn>
    </template>
  </v-alert>

  <v-skeleton-loader
    v-else-if="!resourceTypes"
    type="table-row-divider@6"
  />

  <base-empty-state
    v-else-if="resourceTypes.length === 0"
    icon="mdi-shape-outline"
    :title="$t('devices.types.empty')"
    :text="$t('devices.types.emptyText')"
  />

  <template v-else>
    <v-text-field
      v-model="search"
      class="slm-search"
      :placeholder="$t('devices.types.search')"
      :aria-label="$t('devices.types.search')"
      prepend-inner-icon="mdi-magnify"
      density="compact"
      hide-details
      clearable
    />
    <ResourcesTableTypes
      :resource-types="resourceTypes"
      :search="search ?? ''"
      @resource-type-selected="type => { selected = type }"
    />
  </template>

  <DeviceTypeInfoView
    :resource-type="selected"
    @closed="selected = null"
  />
</template>

<script setup lang="ts">
import {ref} from 'vue';
import ResourceManagementClient from '@/api/resource-management/resource-management-client';
import type {ResourceType} from '@/api/resource-management/client';
import logRequestError from '@/api/restApiHelper';
import ResourcesTableTypes from '@/components/resources/ResourcesTableTypes.vue';
import DeviceTypeInfoView from '@/components/resources/devicetypeinfo/DeviceTypeInfoView.vue';

const resourceTypes = ref<ResourceType[]>();
const selected = ref<ResourceType | null>(null);
const search = ref<string | null>('');
const failed = ref(false);

async function load() {
  failed.value = false;
  try {
    resourceTypes.value = (await ResourceManagementClient.resourceTypesApi.getResourceTypes()).data ?? [];
  } catch (e) {
    logRequestError(e);
    failed.value = true;
  }
}
void load();
</script>

<style lang="scss">
.slm-search { width: min(420px, 100%); }
</style>
