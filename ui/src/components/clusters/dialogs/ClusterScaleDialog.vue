<template>
  <v-dialog
    :model-value="cluster !== null"
    width="520"
    @update:model-value="value => { if (!value) close() }"
  >
    <v-card
      v-if="cluster"
      class="pa-6"
    >
      <h2>{{ $t(action === 'up' ? 'devices.clusters.addNodeTo' : 'devices.clusters.removeNodeFrom', {name: cluster.name}) }}</h2>
      <div class="slm-bulk-form">
        <DeviceSelect
          v-if="action === 'up'"
          v-model="resourceId"
          :label="$t('devices.device')"
          :item-disabled="device => !!device.clusterMember"
        />
        <template v-else>
          <v-select
            v-model="role"
            :items="memberTypes"
            item-title="prettyName"
            item-value="name"
            :label="$t('devices.clusters.role')"
          />
          <v-select
            v-if="removable.length"
            v-model="resourceId"
            :items="removable"
            item-title="Node"
            item-value="ID"
            :label="$t('devices.clusters.node')"
          />
          <v-alert
            v-else-if="role"
            type="info"
          >
            {{ $t('devices.clusters.noRemovable') }}
          </v-alert>
        </template>
      </div>
      <div class="slm-dialog-actions">
        <base-blocked-hint :show="!resourceId" />
        <v-btn @click="close">
          {{ $t('devices.cancel') }}
        </v-btn>
        <v-btn
          color="primary"
          :disabled="!resourceId"
          @click="submit"
        >
          {{ $t(action === 'up' ? 'devices.clusters.addNode' : 'devices.clusters.removeNode') }}
        </v-btn>
      </div>
    </v-card>
  </v-dialog>
</template>

<script setup lang="ts">
import {computed, ref, watch} from 'vue';
import ResourceManagementClient from '@/api/resource-management/resource-management-client';
import logRequestError from '@/api/restApiHelper';
import DeviceSelect from '@/components/resources/DeviceSelect.vue';
import {useGatedResourceJobsStore} from '@/stores/gatedResourceJobsStore';
import {useResourceClustersStore} from '@/stores/resourceClustersStore';

const props = defineProps<{action: 'up' | 'down'}>();
const store = useResourceClustersStore();
const cluster = computed(() => store.selectedClusterForScale);
const resourceId = ref<string | null>(null);
const role = ref<string | null>(null);

const memberTypes = computed(() => store.availableClusterTypes.find(({name}) => name === cluster.value?.clusterType)?.clusterMemberTypes
  ?? cluster.value?.clusterMemberTypes ?? []);

/** Nodes of the role, as long as more than its minimum are left. */
const removable = computed(() => {
  const type = memberTypes.value.find(({name}) => name === role.value);
  const nodes = cluster.value?.nodes.filter(({ID}) => cluster.value?.memberMapping[ID] === type?.name) ?? [];
  return type?.scalable && nodes.length > (type.minNumber ?? 0) ? nodes : [];
});

watch(role, () => {
  resourceId.value = null;
});

async function submit() {
  const api = ResourceManagementClient.clusterApi;
  try {
    const response = await (props.action === 'up'
      ? api.addClusterMember(cluster.value!.id, resourceId.value!)
      : api.removeClusterMember(cluster.value!.id, resourceId.value!));
    useGatedResourceJobsStore().noticeIfWaiting(response);
    void store.getCluster();
    close();
  } catch (e) {
    logRequestError(e);
  }
}

function close() {
  resourceId.value = null;
  role.value = null;
  store.selectedClusterForScale = null;
}
</script>
