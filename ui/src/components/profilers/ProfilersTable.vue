<template>
  <base-empty-state
    v-if="profilers.length === 0"
    icon="mdi-file-search-outline"
    :title="$t('admin.profilers.empty')"
    :text="$t('admin.profilers.emptyText')"
  />
  <base-material-card v-else>
    <v-data-table
      class="slm-stack"
      :headers="headers"
      :items="profilers"
      :items-per-page="25"
      :hide-default-footer="profilers.length <= 25"
      :cell-props="stackedCells"
      item-value="id"
    >
      <template #item.name="{ item }">
        <b>{{ item.name }}</b>
      </template>
      <template #item.action.repo="{ item }">
        <span class="mono profiler-repo">{{ item.action?.repo }}</span>
      </template>
      <template #item.actions="{ item }">
        <RowActionsMenu :items="rowActions(item)" />
      </template>
    </v-data-table>
  </base-material-card>

  <ConfirmDialog
    :show="profilerToDelete !== null"
    attention
    :title="$t('admin.profilers.deleteTitle')"
    :text="$t('admin.profilers.deleteText', {name: profilerToDelete?.name})"
    :confirm-button-label="$t('admin.delete')"
    :cancel-button-label="$t('admin.cancel')"
    :confirm-loading="deleting"
    @canceled="profilerToDelete = null"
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
import type { Profiler } from '@/api/resource-management/client';
import ConfirmDialog from '@/components/base/ConfirmDialog.vue';
import RowActionsMenu from '@/components/tables/RowActionsMenu.vue';
import { useProfilersStore } from '@/stores/profilersStore';

const emit = defineEmits<{ (e: 'edit', profiler: Profiler): void }>();

const { t } = useI18n();
const $toast = useToast();
const profilersStore = useProfilersStore();

const profilerToDelete = ref<Profiler | null>(null);
const deleting = ref(false);

const profilers = computed(() => profilersStore.profilers);

const headers = computed(() => [
  { title: t('admin.name'), key: 'name' },
  { title: t('admin.profilers.repository'), key: 'action.repo' },
  { title: t('admin.profilers.branch'), key: 'action.ref' },
  { title: t('admin.profilers.playbook'), key: 'action.playbook' },
  { title: '', key: 'actions', sortable: false, align: 'end' as const },
]);

async function onDeleteConfirmed() {
  const profiler = profilerToDelete.value;
  if (!profiler) {
    return;
  }
  deleting.value = true;
  try {
    await profilersStore.deleteProfiler(profiler.id);
    $toast.success(t('admin.profilers.deleted'));
  } catch (e) {
    logRequestError(e);
    $toast.error(apiErrorMessage(e, t('admin.profilers.deleteFailed')));
  } finally {
    deleting.value = false;
    profilerToDelete.value = null;
  }
}

const rowActions = (profiler: Profiler) => [
  { key: 'edit', title: t('admin.edit'), icon: 'mdi-pencil', onClick: () => emit('edit', profiler) },
  { key: 'delete', title: t('admin.delete'), icon: 'mdi-delete', color: 'error', onClick: () => { profilerToDelete.value = profiler; } },
];
</script>

<style scoped>
.profiler-repo { overflow-wrap: anywhere; }
</style>
