<template>
  <base-page-header
    :title="$t(`drawer.section.admin.${name}.title`)"
    :text="text ?? $t(`admin.tile.${name}`)"
    :back="{title: $t('admin.title'), to: '/admin'}"
  >
    <slot
      v-if="!loading && !failed"
      name="actions"
    />
  </base-page-header>

  <v-progress-linear
    v-if="loading"
    indeterminate
    color="secondary"
  />
  <base-empty-state
    v-else-if="failed"
    icon="mdi-alert-circle-outline"
    :title="$t('admin.loadFailed')"
  >
    <v-btn @click="emit('retry')">
      {{ $t('admin.retry') }}
    </v-btn>
  </base-empty-state>
  <slot v-else />
</template>

<script setup lang="ts">
/** Frame of a page of the administration: title, way back, state of the store and, as slot `actions`, its buttons. */
import {computed} from 'vue';
import ApiState from '@/api/apiState';

const props = withDefaults(defineProps<{
  /** Last part of the path, e.g. `users` */
  name: string;
  text?: string;
  /** State of the store that provides the data of the page */
  apiState?: number;
}>(), {text: undefined, apiState: ApiState.LOADED});
const emit = defineEmits<{retry: []}>();

const loading = computed(() => props.apiState === ApiState.INIT || props.apiState === ApiState.LOADING);
const failed = computed(() => props.apiState === ApiState.ERROR);
</script>
