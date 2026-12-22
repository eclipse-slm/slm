<template>
  <v-dialog
    :model-value="show"
    width="420"
    @update:model-value="value => { if (!value) emit('closed') }"
  >
    <v-card class="pa-6">
      <h2>{{ $t('devices.columns') }}</h2>
      <v-list class="my-2">
        <v-list-item
          v-for="(column, index) in columns"
          :key="column.key"
        >
          <v-checkbox-btn
            :model-value="!column.hidden"
            :label="$t(column.titleKey)"
            @update:model-value="toggle(column.key)"
          />
          <template #append>
            <v-btn
              icon="mdi-arrow-up"
              variant="text"
              size="small"
              :disabled="index === 0"
              :aria-label="$t('devices.columnUp', {name: $t(column.titleKey)})"
              @click="move(column.key, -1)"
            />
            <v-btn
              icon="mdi-arrow-down"
              variant="text"
              size="small"
              :disabled="index === columns.length - 1"
              :aria-label="$t('devices.columnDown', {name: $t(column.titleKey)})"
              @click="move(column.key, 1)"
            />
          </template>
        </v-list-item>
      </v-list>
      <div class="slm-dialog-actions">
        <v-btn @click="reset">
          {{ $t('devices.columnsReset') }}
        </v-btn>
        <v-btn
          color="primary"
          @click="emit('closed')"
        >
          {{ $t('devices.close') }}
        </v-btn>
      </div>
    </v-card>
  </v-dialog>
</template>

<script setup lang="ts">
import {useDeviceColumns} from '@/components/resources/list/useDeviceColumns';

defineProps<{show: boolean}>();
const emit = defineEmits<{closed: []}>();
const {columns, toggle, move, reset} = useDeviceColumns();
</script>
