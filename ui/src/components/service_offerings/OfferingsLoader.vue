<template>
  <progress-circular v-if="loading" />
  <base-empty-state
    v-else-if="failed"
    icon="mdi-alert-circle-outline"
    :title="$t('catalog.loadFailed')"
    :text="$t('catalog.loadFailedText')"
  >
    <v-btn
      prepend-icon="mdi-refresh"
      @click="store.updateStore()"
    >
      {{ $t('catalog.retry') }}
    </v-btn>
  </base-empty-state>
  <slot v-else />
</template>

<script setup lang="ts">
/** Shows its content as soon as the offerings, vendors and categories are loaded; a later refresh keeps it on screen. */
import {computed} from 'vue';
import ApiState from '@/api/apiState';
import ProgressCircular from '@/components/base/ProgressCircular.vue';
import {useServiceOfferingsStore} from '@/stores/serviceOfferingsStore';

const store = useServiceOfferingsStore();
const loading = computed(() => store.apiState === ApiState.INIT || store.apiState === ApiState.LOADING);
const failed = computed(() => store.apiState === ApiState.ERROR);

if (store.apiState === ApiState.INIT) {
  store.updateStore();
}
</script>
