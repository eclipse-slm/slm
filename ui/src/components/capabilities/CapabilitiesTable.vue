<template>
  <base-empty-state
    v-if="capabilities.length === 0"
    icon="mdi-puzzle-outline"
    :title="$t('admin.capabilities.empty')"
    :text="$t('admin.capabilities.emptyText')"
  />
  <base-material-card v-else>
    <v-data-table
      v-model:expanded="expanded"
      class="slm-stack capability-table"
      :headers="headers"
      :items="capabilities"
      :items-per-page="25"
      :hide-default-footer="capabilities.length <= 25"
      :cell-props="stackedCells"
      item-value="id"
      show-expand
      @click:row="onRowClick"
    >
      <template #item.name="{ item }">
        <v-icon
          :icon="item.logo || 'mdi-puzzle-outline'"
          class="mr-2"
          color="secondary"
        />
        <b>{{ item.name }}</b>
      </template>
      <template #item.capabilityClass="{ item }">
        {{ $t(item.capabilityClass === 'DeploymentCapability' ? 'admin.capabilities.deployment' : 'admin.capabilities.baseConfiguration') }}
      </template>
      <template #item.type="{ item }">
        {{ [...item.type ?? []].join(', ') || '–' }}
      </template>
      <template #item.supportedDeploymentTypes="{ item }">
        {{ item.capabilityClass === 'DeploymentCapability' && [...item.supportedDeploymentTypes ?? []].join(', ') || '–' }}
      </template>
      <template #item.installCount="{ item }">
        {{ $t('admin.capabilities.devices', {count: installCount(item)}, installCount(item)) }}
      </template>
      <template #item.deleteAction="{ item }">
        <span :title="installCount(item) > 0 ? $t('admin.capabilities.installed', {count: installCount(item)}, installCount(item)) : undefined">
          <v-btn
            icon="mdi-delete-outline"
            variant="text"
            size="small"
            color="error"
            :aria-label="$t('admin.delete')"
            :disabled="installCount(item) > 0"
            @click.stop="capabilityToDelete = item"
          />
        </span>
      </template>

      <template #expanded-row="{ columns, item }">
        <tr>
          <td :colspan="columns.length">
            <dl
              v-for="[actionType, action] in Object.entries(item.actions ?? {})"
              :key="actionType"
              class="capability-action"
            >
              <dt>{{ actionType }}</dt>
              <dd class="mono">
                {{ action.repo }} · {{ action.ref }} · {{ action.playbook }}
              </dd>
            </dl>
          </td>
        </tr>
      </template>
    </v-data-table>
  </base-material-card>

  <ConfirmDialog
    :show="capabilityToDelete !== null"
    attention
    :title="$t('admin.capabilities.deleteTitle')"
    :text="$t('admin.capabilities.deleteText', {name: capabilityToDelete?.name})"
    :confirm-button-label="$t('admin.delete')"
    :cancel-button-label="$t('admin.cancel')"
    :confirm-loading="deleting"
    @canceled="capabilityToDelete = null"
    @confirmed="onDeleteConfirmed"
  />
</template>

<script setup lang="ts">
import { computed, ref } from 'vue';
import { useI18n } from 'vue-i18n';
import { apiErrorMessage } from '@/utils/apiError';
import { stackedCells } from '@/utils/stackedCells';
import { useToast } from '@/utils/toast';
import logRequestError from '@/api/restApiHelper';
import ConfirmDialog from '@/components/base/ConfirmDialog.vue';
import { CapabilityInUseError, useCapabilitiesStore } from '@/stores/capabilitiesStore';
import type { GetCapabilities200ResponseInner } from '@/api/resource-management/client';

const { t } = useI18n();
const $toast = useToast();
const capabilitiesStore = useCapabilitiesStore();

const capabilityToDelete = ref<GetCapabilities200ResponseInner | null>(null);
const deleting = ref(false);
const expanded = ref<Array<string | number>>([]);

const capabilities = computed(() => capabilitiesStore.capabilities);

const headers = computed(() => [
  { title: t('admin.name'), key: 'name' },
  { title: t('admin.capabilities.class'), key: 'capabilityClass' },
  { title: t('admin.capabilities.types'), key: 'type', sortable: false },
  { title: t('admin.capabilities.deploymentTypes'), key: 'supportedDeploymentTypes', sortable: false },
  { title: t('admin.capabilities.inUse'), key: 'installCount', sortable: false },
  { title: '', key: 'deleteAction', sortable: false, align: 'end' as const },
  { title: '', key: 'data-table-expand', sortable: false },
]);

function installCount(capability: GetCapabilities200ResponseInner): number {
  return capabilitiesStore.installCountOfCapability(capability.id as string);
}

function onRowClick(_event: MouseEvent, { item }: { item: { id: string | number } }) {
  expanded.value = expanded.value.includes(item.id)
    ? expanded.value.filter((id) => id !== item.id)
    : [...expanded.value, item.id];
}

async function onDeleteConfirmed() {
  const capability = capabilityToDelete.value;
  if (!capability) {
    return;
  }
  deleting.value = true;
  try {
    await capabilitiesStore.deleteCapability(capability.id as string);
    $toast.success(t('admin.capabilities.deleted'));
  } catch (e) {
    if (e instanceof CapabilityInUseError) {
      $toast.error(t('admin.capabilities.installed', { count: e.installCount }, e.installCount));
    } else {
      logRequestError(e);
      $toast.error(apiErrorMessage(e, t('admin.capabilities.deleteFailed')));
    }
  } finally {
    deleting.value = false;
    capabilityToDelete.value = null;
  }
}
</script>

<style scoped>
.capability-table :deep(tbody tr) { cursor: pointer; }

.capability-action {
  display: grid;
  gap: 4px 16px;
  margin: 8px 0;
  grid-template-columns: 110px minmax(0, 1fr);
}

.capability-action dt { color: rgb(var(--v-theme-muted)); }
.capability-action dd { margin: 0; overflow-wrap: anywhere; }
</style>
