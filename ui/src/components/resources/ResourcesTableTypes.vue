<template>
  <v-card>
    <v-data-table
      id="resource-table-types"
      class="slm-stack"
      :cell-props="stackedCells"
      :headers="headers"
      :items="resourceTypes"
      :search="search"
      item-value="typeName"
      :items-per-page="25"
      :no-data-text="$t('devices.types.noMatch')"
      hover
      @click:row="(_: Event, row: {item: ResourceType}) => emit('resource-type-selected', row.item)"
    >
      <template #item.typeName="{ item }">
        <button
          type="button"
          class="font-weight-medium text-left"
          :aria-label="$t('devices.types.open', {name: item.typeName})"
          @click.stop="emit('resource-type-selected', item)"
        >
          {{ item.typeName }}
        </button>
      </template>
      <template #item.count="{ value }">
        {{ $n(value) }}
      </template>
    </v-data-table>
  </v-card>
</template>

<script setup lang="ts">
import {computed} from 'vue';
import {useI18n} from 'vue-i18n';
import type {ResourceType} from '@/api/resource-management/client';
import {stackedCells} from '@/utils/stackedCells';

defineProps<{resourceTypes: ResourceType[], search?: string}>();
const emit = defineEmits<{'resource-type-selected': [ResourceType]}>();
const {t} = useI18n();
const headers = computed(() => [
  {title: t('devices.types.type'), key: 'typeName'},
  {title: t('devices.manufacturer'), key: 'manufacturerName'},
  {title: t('devices.types.devices'), key: 'count', value: (type: ResourceType) => type.resourceInstanceIds?.length ?? 0, align: 'end' as const},
]);
</script>
