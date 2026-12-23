<template>
  <section
    v-if="selected.size > 0"
    class="slm-bulkbar"
    :aria-label="$t('devices.bulk.selection')"
  >
    <strong>{{ $t('devices.bulk.selected', {count: $n(selected.size)}) }}</strong>
    <v-btn
      v-if="total > selected.size"
      variant="text"
      :loading="selectingAll"
      @click="selectAll"
    >
      {{ $t('devices.bulk.selectAll', {count: $n(total)}) }}
    </v-btn>
    <v-spacer />
    <v-btn
      v-for="action in actions"
      :id="`device-bulk-${action.key}`"
      :key="action.key"
      :prepend-icon="action.icon"
      :color="action.key === 'delete' ? 'error' : undefined"
      @click="open = action.key"
    >
      {{ $t(action.titleKey) }}
    </v-btn>
    <v-btn
      icon="mdi-close"
      variant="text"
      size="small"
      :aria-label="$t('devices.bulk.clear')"
      @click="selected = new Set()"
    />

    <component
      :is="action.component"
      v-for="action in dialogs"
      :key="action.key"
      :show="open === action.key"
      :resource-ids="ids"
      @closed="open = undefined"
      @done="emit('done')"
    />
    <ResourcesDeleteDialog
      :show="open === 'delete'"
      :resource-ids="ids"
      @canceled="open = undefined"
      @completed="onDeleted"
    />
  </section>
</template>

<script setup lang="ts">
import {computed, ref} from 'vue';
import {useI18n} from 'vue-i18n';
import resourceQueryApi, {type DeviceFilter} from '@/api/resource-management/resourceQueryApi';
import logRequestError from '@/api/restApiHelper';
import ResourcesDeleteDialog from '@/components/resources/ResourcesDeleteDialog.vue';
import BulkCapabilityDialog from '@/components/resources/list/BulkCapabilityDialog.vue';
import BulkLocationDialog from '@/components/resources/list/BulkLocationDialog.vue';
import {deviceExtensions, type DeviceBulkAction} from '@/customization/devices';
import {useToast} from '@/utils/toast';

const props = defineProps<{total: number, filter: DeviceFilter}>();
const emit = defineEmits<{done: []}>();
const selected = defineModel<Set<string>>('selected', {required: true});

const {t, n} = useI18n();
const $toast = useToast();
const open = ref<string>();
const selectingAll = ref(false);
const ids = computed(() => [...selected.value]);

const dialogs: DeviceBulkAction[] = [
  ...deviceExtensions.bulkActions,
  {key: 'capability', titleKey: 'devices.bulk.installCapability', icon: 'mdi-puzzle-outline', component: BulkCapabilityDialog},
  {key: 'location', titleKey: 'devices.bulk.setLocation', icon: 'mdi-map-marker-outline', component: BulkLocationDialog},
];
const actions = [...dialogs, {key: 'delete', titleKey: 'devices.delete', icon: 'mdi-delete-outline'}];

/** Devices that could not be deleted stay selected. */
function onDeleted(deleted: string[]) {
  open.value = undefined;
  const gone = new Set(deleted);
  selected.value = new Set(ids.value.filter(id => !gone.has(id)));
  emit('done');
}

/** Fixes the devices now: devices that match the filter later are not part of the selection. */
async function selectAll() {
  selectingAll.value = true;
  try {
    const result = await resourceQueryApi.ids(props.filter);
    selected.value = new Set(result.ids);
    if (result.truncated) {
      $toast.warning(t('devices.bulk.truncated', {count: n(result.ids.length), total: n(result.total)}));
    }
  } catch (e) {
    logRequestError(e);
  } finally {
    selectingAll.value = false;
  }
}
</script>

<style lang="scss">
.slm-bulkbar {
  position: sticky;
  top: 72px;
  z-index: 3;
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  align-items: center;
  padding: 10px 16px;
  border-radius: 14px;
  background: rgb(var(--v-theme-active));
  color: rgb(var(--v-theme-heading));
}
</style>
