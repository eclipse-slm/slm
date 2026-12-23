<template>
  <ConfirmDialog
    :show="show"
    :title="$t('devices.deleteTitle')"
    :cancel-button-label="$t(running ? 'devices.deleteStop' : 'devices.cancel')"
    :confirm-button-label="$t('devices.delete')"
    :confirm-button-disabled="tooMany || running"
    width="520"
    attention
    @canceled="onCancel"
    @confirmed="remove"
  >
    <template #content>
      <v-alert
        v-if="tooMany"
        type="warning"
      >
        {{ $t('devices.deleteTooMany', {max: MAX_BULK_DEVICES, count: $n(resourceIds.length)}) }}
      </v-alert>
      <template v-else>
        <p>
          {{ resourceIds.length === 1
            ? $t('devices.deleteOne', {name: nameOf(resourceIds[0])})
            : $t('devices.deleteText', {count: $n(resourceIds.length)}) }}
        </p>
        <ul
          v-if="resourceIds.length > 1"
          class="my-3 ml-5"
        >
          <li
            v-for="id in resourceIds.slice(0, SHOWN)"
            :key="id"
          >
            {{ nameOf(id) }}
          </li>
          <li
            v-if="resourceIds.length > SHOWN"
            class="text-muted"
          >
            {{ $t('devices.deleteMore', {count: $n(resourceIds.length - SHOWN)}) }}
          </li>
        </ul>
        <template v-if="running">
          <v-progress-linear
            :model-value="done / entries.length * 100"
            color="secondary"
            rounded
          />
          <p
            aria-live="polite"
            class="mt-2"
          >
            {{ $t('devices.deleteProgress', {done: $n(done), total: $n(entries.length)}) }}
          </p>
        </template>
      </template>
    </template>
  </ConfirmDialog>
</template>

<script setup lang="ts">
import {computed} from 'vue';
import {useI18n} from 'vue-i18n';
import ResourceManagementClient from '@/api/resource-management/resource-management-client';
import ConfirmDialog from '@/components/base/ConfirmDialog.vue';
import {useDeviceNamesStore} from '@/stores/deviceNamesStore';
import {useResourceDevicesStore} from '@/stores/resourceDevicesStore';
import {MAX_BULK_DEVICES, useBulkRun} from '@/utils/bulkRun';
import {useToast} from '@/utils/toast';

const SHOWN = 8;

const props = defineProps<{show: boolean, resourceIds: string[]}>();
/** `completed` gets the devices that were deleted; the others are still there. */
const emit = defineEmits<{canceled: [], completed: [deleted: string[]]}>();

const {t, n} = useI18n();
const $toast = useToast();
const store = useResourceDevicesStore();
const names = useDeviceNamesStore();
const nameOf = (id: string) => names.nameOf(id) ?? id;
const tooMany = computed(() => props.resourceIds.length > MAX_BULK_DEVICES);

const {entries, running, stoppedBy, done, run, cancel} = useBulkRun(async id => {
  await ResourceManagementClient.resourcesApi.deleteResource(id);
  return 'started';
});

function onCancel() {
  if (running.value) {
    cancel();
  } else {
    emit('canceled');
  }
}

async function remove() {
  await run([...props.resourceIds]);
  const deleted = entries.value.filter(({state}) => state === 'started').map(({id}) => id);
  const failed = entries.value.filter(({state}) => state === 'failed');
  if (failed.length > 0) {
    const notStarted = entries.value.filter(({state}) => state === 'not-started').length;
    $toast.error([
      t('devices.deleteFailed', {count: n(failed.length)}, failed.length),
      failed[0].message,
      stoppedBy.value === 'failures' && notStarted > 0 ? t('devices.deleteStopped', {count: n(notStarted)}, notStarted) : '',
    ].filter(Boolean).join(' '));
  }
  // Only now: the pages react to a removed device
  deleted.forEach(id => store.deleteResource(id));
  emit('completed', deleted);
}
</script>
