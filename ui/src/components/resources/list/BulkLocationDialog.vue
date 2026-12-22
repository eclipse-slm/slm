<template>
  <v-dialog
    :model-value="show"
    width="520"
    @update:model-value="value => { if (!value) emit('closed') }"
  >
    <v-card class="pa-6">
      <h2>{{ $t('devices.bulk.locationTitle') }}</h2>
      <div class="slm-bulk-form">
        <p>{{ $t('devices.bulk.selected', {count: $n(resourceIds.length)}) }}</p>
        <LocationSelect
          v-model="locationId"
          :label="$t('devices.bulk.newLocation')"
          hide-details
        />
        <p class="text-muted">
          {{ $t('devices.bulk.locationHint') }}
        </p>
        <v-alert
          v-if="error"
          type="error"
        >
          {{ error }}
        </v-alert>
      </div>
      <div class="slm-dialog-actions">
        <v-btn @click="emit('closed')">
          {{ $t('devices.cancel') }}
        </v-btn>
        <v-btn
          color="primary"
          :loading="saving"
          @click="save"
        >
          {{ locationId ? $t('devices.bulk.setLocation') : $t('devices.bulk.removeLocation') }}
        </v-btn>
      </div>
    </v-card>
  </v-dialog>
</template>

<script setup lang="ts">
import {ref, watch} from 'vue';
import {useI18n} from 'vue-i18n';
import resourceQueryApi from '@/api/resource-management/resourceQueryApi';
import LocationSelect from '@/components/resources/LocationSelect.vue';
import {useResourceDevicesStore} from '@/stores/resourceDevicesStore';
import {requestErrorText} from '@/utils/bulkRun';
import {useToast} from '@/utils/toast';

const props = defineProps<{show: boolean, resourceIds: string[], current?: string | null}>();
const emit = defineEmits<{closed: [], done: []}>();

const {t, n} = useI18n();
const $toast = useToast();
const store = useResourceDevicesStore();
const locationId = ref<string | null>(null);
const saving = ref(false);
const error = ref('');

watch(() => props.show, show => {
  if (show) {
    locationId.value = props.current ?? null;
    error.value = '';
  }
});

async function save() {
  saving.value = true;
  error.value = '';
  try {
    const {changed, skipped} = await resourceQueryApi.setLocation({ids: props.resourceIds}, locationId.value);
    // Devices that are open have to show the new location as well
    await Promise.all(props.resourceIds.filter(id => store.resourceById(id)).map(id => store.getResourceById(id)));
    store.revision++;
    const text = t('devices.bulk.locationDone', {count: n(changed)});
    if (skipped.length) {
      $toast.warning(`${text} ${t('devices.bulk.locationSkipped', {count: n(skipped.length)})}`);
    } else {
      $toast.success(text);
    }
    emit('done');
    emit('closed');
  } catch (e) {
    error.value = requestErrorText(e);
  } finally {
    saving.value = false;
  }
}
</script>
