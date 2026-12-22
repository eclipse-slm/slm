<template>
  <base-material-card :title="title">
    <template #after-heading>
      <v-btn
        v-if="running"
        prepend-icon="mdi-stop"
        :disabled="stoppedBy !== undefined"
        @click="$emit('cancel')"
      >
        {{ $t('catalog.order.stop') }}
      </v-btn>
    </template>

    <div
      class="mb-3"
      aria-live="polite"
    >
      <v-progress-linear
        v-if="running"
        :model-value="done / entries.length * 100"
        color="secondary"
        rounded
        height="6"
        class="mb-3"
      />
      <div class="d-flex flex-wrap ga-2">
        <base-status-chip
          v-for="{state, count} in counts"
          :key="state"
          v-bind="LOOK[state]"
          :text="`${count} · ${$t(`catalog.order.states.${state}`)}`"
        />
      </div>
      <v-alert
        v-if="stoppedBy && !running"
        type="warning"
        class="mt-3"
        :text="$t(`catalog.order.stoppedBy.${stoppedBy}`)"
      />
      <p class="text-muted mt-3 mb-0">
        {{ $t(running ? 'catalog.order.keepOpen' : 'catalog.order.startedOnly') }}
      </p>
    </div>

    <v-data-table
      class="slm-stack slm-order-results"
      :items="entries"
      :headers="headers"
      item-value="id"
      :items-per-page="25"
      :hide-default-footer="entries.length <= 25"
    >
      <template #item="{item}">
        <tr>
          <td><strong>{{ nameOf(item.id) }}</strong></td>
          <td>
            <base-status-chip
              v-bind="LOOK[item.state]"
              :text="$t(`catalog.order.states.${item.state}`)"
            />
          </td>
          <td class="slm-order-results__reason">
            {{ item.message }}
          </td>
        </tr>
      </template>
    </v-data-table>

    <template
      v-if="!running"
      #actions
    >
      <div class="d-flex flex-wrap ga-2 pa-2">
        <v-btn
          color="primary"
          to="/services/instances"
        >
          {{ $t('catalog.order.showServices') }}
        </v-btn>
        <v-btn
          v-if="entries.some(entry => entry.state === 'waiting-approval')"
          to="/change-requests"
        >
          {{ $t('catalog.order.showChangeRequests') }}
        </v-btn>
        <v-btn
          v-if="retryCount > 0"
          @click="$emit('retry')"
        >
          {{ $t('catalog.order.retry', {count: retryCount}, retryCount) }}
        </v-btn>
      </div>
    </template>
  </base-material-card>
</template>

<script setup lang="ts">
/** Progress and result of an order for several devices. */
import {computed} from 'vue';
import {useI18n} from 'vue-i18n';
import type {BulkEntry, BulkState} from '@/utils/bulkRun';

const props = defineProps<{
  entries: BulkEntry[];
  running: boolean;
  done: number;
  stoppedBy?: 'user' | 'failures';
  retryCount: number;
  nameOf: (id: string) => string;
}>();

defineEmits<{cancel: [], retry: []}>();

const {t} = useI18n();

const LOOK = {
  started: {tone: 'success'},
  'waiting-approval': {tone: 'warning', icon: 'mdi-account-clock-outline'},
  'waiting-window': {tone: 'warning', icon: 'mdi-calendar-clock-outline'},
  failed: {tone: 'error'},
  'not-started': {tone: 'neutral'},
  running: {tone: 'info', live: true},
  queued: {tone: 'neutral', icon: 'mdi-dots-horizontal'},
} as const satisfies Record<BulkState, object>;

const counts = computed(() => (Object.keys(LOOK) as BulkState[])
  .map(state => ({state, count: props.entries.filter(entry => entry.state === state).length}))
  .filter(({count}) => count > 0));
const title = computed(() => props.running
  ? t('catalog.order.running', {done: props.done, total: props.entries.length})
  : t('catalog.order.finished'));
const headers = computed(() => [
  {title: t('catalog.order.device'), value: 'id'},
  {title: t('catalog.order.state'), value: 'state'},
  {title: t('catalog.order.reason'), value: 'message'},
]);
</script>

<style lang="scss">
.slm-card__body > .slm-order-results.v-table { margin-top: 0; }
.slm-order-results__reason { overflow-wrap: anywhere; }
</style>
