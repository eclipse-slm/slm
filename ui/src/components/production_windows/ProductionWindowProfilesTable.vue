<template>
  <div>
    <base-empty-state
      v-if="profiles.length === 0"
      icon="mdi-calendar-clock"
      :title="t(`${prefix}.Profiles.None`)"
      :text="$t('admin.windows.emptyText')"
    />
    <base-material-card v-else>
      <v-data-table
        class="slm-stack"
        :headers="headers"
        :items="profiles"
        :items-per-page="25"
        :hide-default-footer="profiles.length <= 25"
        :cell-props="stackedCells"
        item-value="id"
      >
        <template #item.name="{ item }">
          <b>{{ item.name }}</b>
          <div
            v-if="item.description"
            class="text-muted"
          >
            {{ item.description }}
          </div>
        </template>
        <template #item.window="{ item }">
          {{ windowText(item) }}
        </template>
        <template #item.conditions="{ item }">
          <div
            v-for="(condition, index) in item.conditions ?? []"
            :key="index"
          >
            {{ condition.idShortPath }} {{ t(`${prefix}.Operators.${condition.operator}`) }} {{ (condition.values ?? []).join(', ') }}
          </div>
          <span v-if="!item.conditions?.length">–</span>
        </template>
        <template #item.resources="{ item }">
          {{ assignedCount(item.id) }}
        </template>
        <template #item.actions="{ item }">
          <RowActionsMenu :items="rowActions(item)" />
        </template>
      </v-data-table>
    </base-material-card>

    <ConfirmDialog
      :show="profileToDelete !== null"
      attention
      :title="t(`${prefix}.Profiles.DeleteTitle`)"
      :text="t(`${prefix}.Profiles.DeleteText`, { name: profileToDelete?.name ?? '' })"
      :confirm-button-label="t(`${prefix}.Profiles.Delete`)"
      :cancel-button-label="t(`${prefix}.Form.Cancel`)"
      :confirm-loading="deleting"
      @canceled="profileToDelete = null"
      @confirmed="onDeleteConfirmed"
    />
  </div>
</template>

<script setup lang="ts">
import { computed, ref } from 'vue';
import { useI18n } from 'vue-i18n';
import { stackedCells } from '@/utils/stackedCells';
import { useToast } from '@/utils/toast';
import logRequestError from '@/api/restApiHelper';
import type { ProductionWindowProfile } from '@/api/resource-management/client';
import ConfirmDialog from '@/components/base/ConfirmDialog.vue';
import RowActionsMenu from '@/components/tables/RowActionsMenu.vue';
import { useProductionWindowsStore } from '@/stores/productionWindowsStore';

const emit = defineEmits<{ (e: 'edit', profile: ProductionWindowProfile): void }>();

const { t } = useI18n();
const $toast = useToast();
const store = useProductionWindowsStore();
const prefix = 'ProductionWindows';

const profileToDelete = ref<ProductionWindowProfile | null>(null);
const deleting = ref(false);

const profiles = computed(() => store.profiles);

const headers = computed(() => [
  { title: t(`${prefix}.Profiles.Columns.Name`), key: 'name' },
  { title: t(`${prefix}.Profiles.Columns.Window`), key: 'window', sortable: false },
  { title: t(`${prefix}.Profiles.Columns.Conditions`), key: 'conditions', sortable: false },
  { title: t(`${prefix}.Profiles.Columns.Timeout`), key: 'timeoutMinutes' },
  { title: t(`${prefix}.Profiles.Columns.Resources`), key: 'resources', sortable: false },
  { title: '', key: 'actions', sortable: false, align: 'end' as const },
]);

function windowText(profile: ProductionWindowProfile) {
  return [...profile.windowVariables ?? [], ...(profile.nonProductionTime ? [t(`${prefix}.Profiles.NonProductionTime`)] : [])].join(', ') || '–';
}

function assignedCount(profileId?: string) {
  return store.assignments.filter(assignment => assignment.profileId === profileId).length;
}

async function onDeleteConfirmed() {
  const profile = profileToDelete.value;
  if (!profile?.id) {
    return;
  }
  deleting.value = true;
  try {
    await store.deleteProfile(profile.id);
    $toast.success(t(`${prefix}.Profiles.Deleted`));
  } catch (e) {
    logRequestError(e);
    const response = (e as { response?: { status?: number; data?: { message?: string } } })?.response;
    if (response?.status === 409) {
      $toast.error(t(`${prefix}.Profiles.DeleteConflict`, { detail: response.data?.message ?? '' }));
    } else {
      $toast.error(t(`${prefix}.Profiles.DeleteFailed`));
    }
  } finally {
    deleting.value = false;
    profileToDelete.value = null;
  }
}

const rowActions = (profile: ProductionWindowProfile) => [
  { key: 'edit', title: t(`${prefix}.Profiles.Edit`), icon: 'mdi-pencil', onClick: () => emit('edit', profile) },
  {
    key: 'delete', title: t(`${prefix}.Profiles.Delete`), icon: 'mdi-delete', color: 'error',
    onClick: () => { profileToDelete.value = profile; },
  },
];
</script>
