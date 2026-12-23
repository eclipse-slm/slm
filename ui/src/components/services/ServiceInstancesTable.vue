<template>
  <v-card>
    <div class="service-filters">
      <v-text-field
        v-model="filter.text"
        class="service-filters__search"
        :label="t('services.search')"
        prepend-inner-icon="mdi-magnify"
        density="compact"
        clearable
        hide-details
      />
      <v-select
        v-model="filter.versionId"
        class="service-filters__version"
        :items="versionItems"
        :label="t('services.version')"
        density="compact"
        clearable
        hide-details
      />
      <v-btn
        :color="filter.updateAvailable ? 'secondary' : undefined"
        prepend-icon="mdi-arrow-up-circle-outline"
        :aria-pressed="filter.updateAvailable"
        @click="filter.updateAvailable = !filter.updateAvailable"
      >
        {{ t('services.updateCount', {n: updateCount}) }}
      </v-btn>
      <v-btn
        :color="grouped ? 'secondary' : undefined"
        prepend-icon="mdi-group"
        :aria-pressed="grouped"
        @click="toggleGroups"
      >
        {{ t('services.groupBy') }}
      </v-btn>
      <v-spacer />
      <v-btn
        v-if="selectedIds.length > 0"
        color="primary"
        prepend-icon="mdi-update"
        :disabled="rolloutOfferingId === undefined"
        @click="rolloutDialog = true"
      >
        {{ t('ServiceRollouts.bulkAction', {n: selectedIds.length}) }}
      </v-btn>
    </div>
    <p
      v-if="selectedIds.length > 0 && rolloutOfferingId === undefined"
      class="px-4 pb-3 text-muted"
    >
      {{ t('ServiceRollouts.bulkActionHint') }}
    </p>

    <v-data-table
      id="table-service-instances"
      v-model="selectedRows"
      class="slm-stack"
      :headers="headers"
      :items="rows"
      :items-per-page="25"
      :loading="loading"
      :no-data-text="t('services.noMatch')"
      item-value="rowId"
      show-select
      :row-props="rowProps"
      :group-by="groupBy"
      @click:row="(_event: unknown, row: { item: ServiceRow }) => emit('open', row.item)"
      @update:current-items="onPageItems"
    >
      <template #group-header="{ item, columns, toggleGroup, isGroupOpen }">
        <tr>
          <td :colspan="columns.length">
            <v-btn
              :icon="isGroupOpen(item) ? '$expand' : '$next'"
              size="small"
              variant="text"
              :aria-label="String(item.value)"
              @click="toggleGroup(item)"
            />
            <strong>{{ item.value }}</strong>
          </td>
        </tr>
      </template>

      <template #item.name="{ item }">
        <div class="service-name">
          <router-link
            class="service-name__link"
            :to="servicePath(item)"
            @click.stop
          >
            {{ item.name }}
          </router-link>
          <span class="text-muted">{{ item.version }}</span>
          <ServiceStatusChips :row="item" />
        </div>
        <span
          class="mono text-muted"
          :title="item.instance.id"
        >{{ item.instance.id?.substring(0, 8) }}</span>
      </template>

      <template #item.target="{ item }">
        <TargetLabel :resource-id="item.instance.resourceId" />
      </template>

      <template #item.ports="{ item }">
        <ServicePortLinks :instance="item.instance" />
      </template>

      <template #item.tags="{ item }">
        <v-chip
          v-for="tag in item.instance.tags"
          :key="tag"
          class="mr-1"
        >
          {{ tag }}
        </v-chip>
      </template>

      <template #item.actions="{ item }">
        <RowActionsMenu
          :items="rowActions(item)"
          :tooltip="t('services.actions')"
        />
      </template>
    </v-data-table>

    <ServiceActionDialogs :dialogs="dialogs" />

    <ServiceRolloutDialog
      v-if="rolloutOfferingId !== undefined"
      :show="rolloutDialog"
      :service-offering-id="rolloutOfferingId"
      :service-instance-ids="selectedIds"
      @closed="rolloutDialog = false"
    />
  </v-card>
</template>

<script setup lang="ts">
import {computed, reactive, ref} from "vue";
import {useI18n} from "vue-i18n";
import {useRouter} from "vue-router";
import RowActionsMenu from "@/components/tables/RowActionsMenu.vue";
import type {RowAction} from "@/components/tables/rowActions";
import ServiceRolloutDialog from "@/components/service_rollouts/ServiceRolloutDialog.vue";
import {commonServiceOfferingId} from "@/components/service_rollouts/serviceRollouts";
import ServiceActionDialogs from "@/components/services/ServiceActionDialogs.vue";
import ServicePortLinks from "@/components/services/ServicePortLinks.vue";
import ServiceStatusChips from "@/components/services/ServiceStatusChips.vue";
import TargetLabel from "@/components/services/TargetLabel.vue";
import {
  filterServices,
  groupServices,
  type ServiceFilter,
  type ServiceRow,
} from "@/components/services/serviceInstances";
import {useServiceActions} from "@/components/services/useServiceActions";
import {useServiceRows} from "@/components/services/useServiceRows";
import {useServiceInstancesStore} from "@/stores/serviceInstancesStore";

const props = defineProps<{
  loading?: boolean;
  /** Row shown in the preview */
  active?: string;
}>();
const emit = defineEmits<{
  open: [row: ServiceRow];
  /** The rows on the current page that can be seen, in their order */
  shown: [rows: ServiceRow[]];
}>();

const {t} = useI18n();
const router = useRouter();
const instancesStore = useServiceInstancesStore();
const toRow = useServiceRows();
const {actions, dialogs} = useServiceActions();

const filter = reactive<ServiceFilter>({text: '', versionId: null, updateAvailable: false});
const grouped = ref(false);
const selectedRows = ref<string[]>([]);
const rolloutDialog = ref(false);

const services = computed<ServiceRow[]>(() => instancesStore.services.map(toRow));

const filtered = computed(() => filterServices(services.value, filter));
const rows = computed(() => grouped.value
  ? groupServices(filtered.value, id => instancesStore.serviceInstanceGroupById(id)?.name, t('services.noGroup'))
  : filtered.value);
const updateCount = computed(() => services.value.filter(row => row.updateAvailable).length);

// Constant as long as nothing changes: a new array makes the table build its rows again
const groupBy = computed(() => grouped.value ? [{key: 'groupName', order: 'asc' as const}] : []);

/** What the table shows on its page: the rows, and the headings of the groups. The rows of a folded group are left out. */
function onPageItems(items: unknown) {
  emit('shown', (items as { type: string, raw: ServiceRow }[]).filter(({type}) => type === 'item').map(({raw}) => raw));
}

const versionItems = computed(() => {
  const items = new Map<string, { title: string, count: number }>();
  services.value.forEach(row => {
    const id = row.instance.serviceOfferingVersionId;
    if (id) {
      items.set(id, {title: `${row.name} ${row.version}`, count: (items.get(id)?.count ?? 0) + 1});
    }
  });
  return [...items].map(([value, item]) => ({value, title: `${item.title} (${item.count})`}))
    .sort((a, b) => a.title.localeCompare(b.title));
});

/** Selected instances that are shown; a filter must not leave invisible ones in the selection. */
const selectedInstances = computed(() => {
  const chosen = new Set(selectedRows.value);
  return [...new Map(rows.value.filter(row => chosen.has(row.rowId)).map(row => [row.instance.id!, row.instance])).values()];
});
const selectedIds = computed(() => selectedInstances.value.map(instance => instance.id!));
/** Offering of the selected instances for a rollout; undefined if none or instances of several are selected. */
const rolloutOfferingId = computed(() => commonServiceOfferingId(selectedInstances.value));

const headers = computed(() => [
  column('name'),
  column('target'),
  column('ports', false),
  column('tags', false),
  {title: '', key: 'actions', sortable: false, align: 'end' as const},
]);

function column(key: string, sortable = true) {
  const title = t(`services.column.${key}`);
  return {title, key, sortable, cellProps: {'data-label': key === 'name' ? undefined : title}};
}

function rowProps({item}: { item: ServiceRow }) {
  return {class: ['service-row', {
    'text-muted': item.instance.markedForDelete,
    'service-row--active': item.rowId === props.active,
  }]};
}

const servicePath = (row: ServiceRow) => `/services/instances/${row.instance.id}`;

function toggleGroups() {
  grouped.value = !grouped.value;
  selectedRows.value = [];
}

const rowActions = (row: ServiceRow): RowAction[] => [
  {key: 'details', title: t('services.details'), icon: 'mdi-information-outline', onClick: () => {
    void router.push(servicePath(row));
  }},
  ...actions(row),
];
</script>

<style scoped lang="scss">
.service-filters {
  display: flex;
  flex-wrap: wrap;
  gap: 10px;
  align-items: center;
  padding: 16px;

  &__search { flex: 2 1 240px; max-width: 420px; }
  &__version { flex: 1 1 200px; max-width: 300px; }
}

.service-name {
  display: flex;
  flex-wrap: wrap;
  gap: 4px 8px;
  align-items: center;

  &__link { font-weight: 600; color: rgb(var(--v-theme-heading)); text-decoration: none; }
  &__link:hover { text-decoration: underline; }
}

:deep(.service-row) { cursor: pointer; }
:deep(.service-row--active) { background: rgb(var(--v-theme-active)); }
</style>
