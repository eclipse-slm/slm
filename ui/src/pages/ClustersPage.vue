<template>
  <base-page-header
    :title="$t('devices.clusters.title')"
    :text="$t('devices.clusters.text')"
  >
    <v-btn
      id="resources-button-add-resource"
      color="primary"
      prepend-icon="mdi-plus"
      @click="showCreateDialog = true"
    >
      {{ $t('devices.clusters.add') }}
    </v-btn>
  </base-page-header>

  <GatedResourceJobsTable />

  <v-skeleton-loader
    v-if="store.apiState === ApiState.INIT"
    type="table-row-divider@4"
  />
  <base-empty-state
    v-else-if="store.clusters.length === 0"
    icon="mdi-server-network"
    :title="$t('devices.clusters.empty')"
    :text="$t('devices.clusters.emptyText')"
  />
  <ResourcesTableClusters v-else />

  <ClustersCreateDialog
    :show="showCreateDialog"
    @canceled="showCreateDialog = false"
  />
</template>

<script setup lang="ts">
import {ref} from 'vue';
import ApiState from '@/api/apiState';
import ClustersCreateDialog from '@/components/clusters/dialogs/ClustersCreateDialog.vue';
import GatedResourceJobsTable from '@/components/production_windows/GatedResourceJobsTable.vue';
import ResourcesTableClusters from '@/components/resources/ResourcesTableClusters.vue';
import {useResourceClustersStore} from '@/stores/resourceClustersStore';

const store = useResourceClustersStore();
const showCreateDialog = ref(false);
void store.updateStore();
</script>
