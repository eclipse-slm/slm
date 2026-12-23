<template>
  <v-dialog
    :model-value="show"
    width="520"
    @update:model-value="value => { if (!value) emit('closed') }"
  >
    <v-card class="pa-6">
      <h2>{{ location?.id ? $t('devices.locations.edit') : $t('devices.locations.add') }}</h2>
      <form
        class="slm-bulk-form"
        @submit.prevent="save"
      >
        <v-text-field
          id="location-name"
          v-model="name"
          :label="$t('devices.locations.name')"
          :error-messages="error"
          autofocus
        />
        <LocationSelect
          v-model="parentId"
          :label="$t('devices.locations.parent')"
          :exclude="location?.id"
        />
        <v-select
          v-model="level"
          :items="levels"
          :label="$t('devices.locations.level')"
          clearable
        />
        <div class="slm-dialog-actions">
          <base-blocked-hint :show="!name.trim()" />
          <v-btn @click="emit('closed')">
            {{ $t('devices.cancel') }}
          </v-btn>
          <v-btn
            type="submit"
            color="primary"
            :disabled="!name.trim()"
            :loading="saving"
          >
            {{ $t('devices.save') }}
          </v-btn>
        </div>
      </form>
    </v-card>
  </v-dialog>
</template>

<script setup lang="ts">
import {computed, ref, watch} from 'vue';
import {useI18n} from 'vue-i18n';
import locationsApi, {type DeviceLocation, type LocationLevel} from '@/api/resource-management/locationsApi';
import LocationSelect from '@/components/resources/LocationSelect.vue';
import {useResourceDevicesStore} from '@/stores/resourceDevicesStore';
import {requestErrorText} from '@/utils/bulkRun';

/** Without id a new location, below `parentId` if given. */
const props = defineProps<{show: boolean, location?: Partial<DeviceLocation>}>();
const emit = defineEmits<{closed: []}>();

const {t} = useI18n();
const store = useResourceDevicesStore();
const name = ref('');
const parentId = ref<string | null>(null);
const level = ref<LocationLevel | null>(null);
const error = ref('');
const saving = ref(false);
const levels = computed(() => (['SITE', 'AREA', 'LINE'] as const).map(value => ({value, title: t(`devices.locations.levels.${value}`)})));

watch(() => props.show, show => {
  if (show) {
    name.value = props.location?.name ?? '';
    parentId.value = props.location?.parentId ?? null;
    level.value = props.location?.level ?? null;
    error.value = '';
  }
});

async function save() {
  saving.value = true;
  error.value = '';
  const values = {name: name.value.trim(), parentId: parentId.value, level: level.value};
  try {
    await (props.location?.id ? locationsApi.update({id: props.location.id, ...values}) : locationsApi.create(values));
    await store.getLocations();
    emit('closed');
  } catch (e) {
    error.value = requestErrorText(e);
  } finally {
    saving.value = false;
  }
}
</script>
