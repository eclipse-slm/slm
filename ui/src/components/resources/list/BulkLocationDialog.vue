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
          :disabled="withoutLocation"
          hide-details
        />
        <v-checkbox
          v-model="withoutLocation"
          :label="$t('devices.bulk.removeLocation')"
          density="compact"
          hide-details
        />
        <v-alert
          v-if="error"
          type="error"
        >
          {{ error }}
        </v-alert>
      </div>
      <div class="slm-dialog-actions">
        <base-blocked-hint :show="!withoutLocation && !locationId" />
        <v-btn @click="emit('closed')">
          {{ $t('devices.cancel') }}
        </v-btn>
        <v-btn
          color="primary"
          :loading="saving"
          :disabled="!withoutLocation && !locationId"
          @click="save"
        >
          {{ $t(withoutLocation ? 'devices.bulk.removeLocation' : 'devices.bulk.setLocation') }}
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
// Removing has to be chosen, an empty field alone does nothing
const withoutLocation = ref(false);
const saving = ref(false);
const error = ref('');

watch(() => props.show, show => {
  if (show) {
    locationId.value = props.current ?? null;
    withoutLocation.value = false;
    error.value = '';
  }
});

async function save() {
  saving.value = true;
  error.value = '';
  try {
    const {changed, skipped} = await resourceQueryApi.setLocation({ids: props.resourceIds}, withoutLocation.value ? null : locationId.value);
    // Devices that are open have to show the new location as well
    await Promise.all(props.resourceIds.filter(id => store.resourceById(id)).map(id => store.getResourceById(id)));
    store.revision++;
    const text = t('devices.bulk.locationDone', {count: n(changed)}, changed);
    // Devices that already had this location are skipped as well
    const missing = skipped.filter(({reason}) => reason === 'NOT_FOUND').length;
    if (missing > 0) {
      $toast.warning(`${text} ${t('devices.bulk.locationSkipped', {count: n(missing)}, missing)}`);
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
