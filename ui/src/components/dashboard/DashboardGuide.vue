<template>
  <v-card>
    <header class="slm-card__heading">
      <h2>{{ $t('dashboard.start.progress', {done: steps.filter(step => step.done).length}) }}</h2>
    </header>
    <v-list lines="two">
      <v-list-item
        v-for="step in steps"
        :key="step.key"
        :prepend-icon="step.icon"
        :title="$t(`dashboard.start.${step.key}`)"
        :subtitle="$t(`dashboard.start.${step.key}Text`, {count: $n(offerings)})"
      >
        <template #append>
          <base-status-chip
            v-if="step.done"
            tone="success"
            :text="$t('dashboard.start.done')"
          />
          <v-btn
            v-else
            :to="step.to"
            :color="step === next ? 'primary' : undefined"
          >
            {{ $t(step.action) }}
          </v-btn>
        </template>
      </v-list-item>
    </v-list>
  </v-card>
  <p>
    <v-btn
      variant="text"
      @click="emit('skip')"
    >
      {{ $t('dashboard.start.skip') }}
    </v-btn>
  </p>
</template>

<script setup lang="ts">
/** First steps of a new installation, shown until the first service runs. */
import {computed} from 'vue';

const props = defineProps<{devices: number, withCapability: number, offerings: number, services: number}>();
const emit = defineEmits<{skip: []}>();

const steps = computed(() => [
  {key: 'device', icon: 'mdi-monitor', done: props.devices > 0, to: '/resources/instances?add=1', action: 'dashboard.addDevice'},
  {key: 'capability', icon: 'mdi-puzzle-outline', done: props.withCapability > 0, to: '/resources/instances', action: 'dashboard.start.capabilityAction'},
  {key: 'catalog', icon: 'mdi-storefront-outline', done: props.services > 0, to: '/services/offerings', action: 'dashboard.start.catalogAction'},
  {key: 'service', icon: 'mdi-rocket-launch-outline', done: props.services > 0, to: '/services/offerings', action: 'dashboard.start.serviceAction'},
]);
const next = computed(() => steps.value.find(({done}) => !done));
</script>
