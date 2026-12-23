<template>
  <v-dialog
    :model-value="resourceType !== null"
    width="1000"
    scrollable
    @update:model-value="value => { if (!value) emit('closed') }"
  >
    <v-card v-if="resourceType">
      <header class="slm-card__heading">
        <span class="slm-card__icon"><v-icon icon="mdi-shape-outline" /></span>
        <div>
          <h2>{{ resourceType.typeName }}</h2>
          <span class="text-muted">{{ resourceType.manufacturerName }}</span>
        </div>
        <v-spacer />
        <v-btn
          icon="mdi-close"
          variant="text"
          :aria-label="$t('devices.close')"
          @click="emit('closed')"
        />
      </header>
      <v-tabs v-model="tab">
        <v-tab value="devices">
          {{ $t('devices.types.devices') }} ({{ $n(ids.length) }})
        </v-tab>
        <v-tab value="firmware">
          {{ $t('devices.firmware') }}
        </v-tab>
      </v-tabs>
      <v-card-text>
        <v-data-table
          v-if="tab === 'devices'"
          :headers="[{title: $t('devices.device'), key: 'name'}, {title: $t('devices.ip'), key: 'ip'}]"
          :items="ids.map(id => ({id}))"
          :items-per-page="25"
        >
          <template #item.name="{ item }">
            <router-link :to="`/resources/instances/${item.id}`">
              {{ names.nameOf(item.id) ?? item.id }}
            </router-link>
          </template>
          <template #item.ip="{ item }">
            <span class="mono">{{ names.devices[item.id]?.ip }}</span>
          </template>
        </v-data-table>
        <DeviceTypeInfoFirmwareView
          v-else
          :resource-type="resourceType"
        />
      </v-card-text>
    </v-card>
  </v-dialog>
</template>

<script setup lang="ts">
import {computed, ref, watch} from 'vue';
import type {ResourceType} from '@/api/resource-management/client';
import DeviceTypeInfoFirmwareView from '@/components/resources/devicetypeinfo/DeviceTypeInfoFirmwareView.vue';
import {useDeviceNamesStore} from '@/stores/deviceNamesStore';

const props = defineProps<{resourceType: ResourceType | null}>();
const emit = defineEmits<{closed: []}>();
const names = useDeviceNamesStore();
const tab = ref('devices');
const ids = computed(() => props.resourceType?.resourceInstanceIds ?? []);

watch(() => props.resourceType, () => {
  tab.value = 'devices';
});
</script>
