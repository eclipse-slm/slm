<template>
  <ConfirmDialog
    :show="show"
    :title="$t('devices.deleteTitle')"
    :cancel-button-label="$t('devices.cancel')"
    :confirm-button-label="$t('devices.delete')"
    width="520"
    attention
    :confirm-loading="deleting"
    @canceled="onCancel"
    @confirmed="remove"
  >
    <template #content>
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
      <p
        v-if="deleting && resourceIds.length > 1"
        aria-live="polite"
      >
        {{ $t('devices.deleteProgress', {done: $n(done), total: $n(resourceIds.length)}) }}
      </p>
    </template>
  </ConfirmDialog>
</template>

<script setup lang="ts">
import {ref} from 'vue';
import {useI18n} from 'vue-i18n';
import ResourceManagementClient from '@/api/resource-management/resource-management-client';
import logRequestError from '@/api/restApiHelper';
import ConfirmDialog from '@/components/base/ConfirmDialog.vue';
import {useDeviceNamesStore} from '@/stores/deviceNamesStore';
import {useResourceDevicesStore} from '@/stores/resourceDevicesStore';
import {mapWithConcurrency} from '@/utils/mapWithConcurrency';
import {useToast} from '@/utils/toast';

const SHOWN = 8;
const MAX_PARALLEL_REQUESTS = 4;

const props = defineProps<{show: boolean, resourceIds: string[]}>();
const emit = defineEmits<{canceled: [], completed: []}>();

const {t, n} = useI18n();
const $toast = useToast();
const store = useResourceDevicesStore();
const names = useDeviceNamesStore();
const nameOf = (id: string) => names.nameOf(id) ?? id;
const deleting = ref(false);
const done = ref(0);

function onCancel() {
  if (!deleting.value) {
    emit('canceled');
  }
}

async function remove() {
  deleting.value = true;
  done.value = 0;
  let failed = 0;
  await mapWithConcurrency([...props.resourceIds], MAX_PARALLEL_REQUESTS, async id => {
    try {
      await ResourceManagementClient.resourcesApi.deleteResource(id);
      store.deleteResource(id);
      done.value++;
    } catch (e) {
      failed++;
      logRequestError(e);
    }
  });
  deleting.value = false;
  if (failed > 0) {
    $toast.error(t('devices.deleteFailed', {count: n(failed)}));
  }
  emit('completed');
}
</script>
