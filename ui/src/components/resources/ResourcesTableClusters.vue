<template>
  <v-card>
    <v-data-table
      v-model:expanded="expanded"
      class="slm-stack"
      :cell-props="stackedCells"
      :headers="headers"
      :items="store.clusters"
      item-value="id"
      show-expand
      hover
      @click:row="(_: Event, row: {item: ClusterRow}) => toggle(row.item)"
    >
      <template #item.name="{ item }">
        <b>{{ item.name }}</b>
        <small class="mono text-muted d-block">{{ item.id }}</small>
      </template>
      <template #item.status="{ item }">
        <base-status-chip
          v-if="item.status"
          v-bind="STATES[item.status] ?? {}"
          :text="$t(`devices.capabilityState.${item.status}`)"
        />
      </template>
      <template #item.nodeCount="{ item }">
        {{ item.nodes.length || $t('devices.clusters.external') }}
      </template>
      <template #item.actions="{ item }">
        <RowActionsMenu :items="actions(item)" />
      </template>
      <template #expanded-row="{ columns, item }">
        <tr>
          <td :colspan="columns.length">
            <v-table density="compact">
              <thead>
                <tr>
                  <th>{{ $t('devices.clusters.node') }}</th>
                  <th>{{ $t('devices.ip') }}</th>
                  <th>{{ $t('devices.clusters.role') }}</th>
                </tr>
              </thead>
              <tbody>
                <tr
                  v-for="node in item.nodes"
                  :key="node.ID"
                >
                  <td>
                    <router-link :to="`/resources/instances/${node.ID}`">
                      {{ node.Node }}
                    </router-link>
                  </td>
                  <td class="mono">
                    {{ node.Address }}
                  </td>
                  <td>{{ role(item, node.ID) }}</td>
                </tr>
              </tbody>
            </v-table>
          </td>
        </tr>
      </template>
    </v-data-table>

    <ClusterDeleteDialog
      :show-dialog="clusterForDelete !== null"
      :cluster="clusterForDelete"
      @canceled="clusterForDelete = null"
      @confirmed="clusterForDelete = null"
    />
    <ClusterScaleDialog :action="scaleAction" />
  </v-card>
</template>

<script setup lang="ts">
import {computed, ref} from 'vue';
import {useI18n} from 'vue-i18n';
import ClusterDeleteDialog from '@/components/clusters/dialogs/ClusterDeleteDialog.vue';
import ClusterScaleDialog from '@/components/clusters/dialogs/ClusterScaleDialog.vue';
import RowActionsMenu from '@/components/tables/RowActionsMenu.vue';
import {useResourceClustersStore} from '@/stores/resourceClustersStore';
import {stackedCells} from '@/utils/stackedCells';

const STATES: Record<string, {tone: 'success' | 'info' | 'warning' | 'error' | 'neutral', icon?: string}> = {
  READY: {tone: 'success'},
  INSTALL: {tone: 'info', icon: 'mdi-progress-download'},
  UNINSTALL: {tone: 'warning'},
  FAILED: {tone: 'error'},
};

const {t} = useI18n();
const store = useResourceClustersStore();
type ClusterRow = typeof store.clusters[number];

const expanded = ref<string[]>([]);
const scaleAction = ref<'up' | 'down'>('up');
const clusterForDelete = ref<ClusterRow | null>(null);

const headers = computed(() => [
  {title: t('devices.clusters.name'), key: 'name'},
  {title: t('devices.clusters.type'), key: 'clusterType'},
  {title: t('devices.clusters.status'), key: 'status'},
  {title: t('devices.clusters.nodes'), key: 'nodeCount'},
  {title: t('devices.clusters.namespace'), key: 'namespace'},
  {title: t('devices.clusters.user'), key: 'username'},
  {title: '', key: 'actions', sortable: false, align: 'end' as const},
]);

const role = (cluster: ClusterRow, nodeId: string) =>
  cluster.clusterMemberTypes.find(({name}) => name === cluster.memberMapping[nodeId])?.prettyName;

// One expanded row at a time
function toggle(cluster: ClusterRow) {
  expanded.value = !expanded.value.includes(cluster.id) && cluster.nodes.length > 0 ? [cluster.id] : [];
}

function scale(cluster: ClusterRow, action: 'up' | 'down') {
  scaleAction.value = action;
  store.selectedClusterForScale = cluster;
}

function actions(cluster: ClusterRow) {
  const disabled = cluster.isManaged || cluster.status !== 'READY';
  return [
    {key: 'add-node', title: t('devices.clusters.addNode'), icon: 'mdi-server-plus', disabled, onClick: () => scale(cluster, 'up')},
    {key: 'remove-node', title: t('devices.clusters.removeNode'), icon: 'mdi-server-minus', disabled, onClick: () => scale(cluster, 'down')},
    {key: 'delete', title: t('devices.clusters.delete'), icon: 'mdi-delete-outline', color: 'error', onClick: () => {
      clusterForDelete.value = cluster;
    }},
  ];
}
</script>
