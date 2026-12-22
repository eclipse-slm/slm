<template>
  <div class="slm-bulk-run">
    <v-progress-linear
      :model-value="entries.length ? done / entries.length * 100 : 0"
      color="secondary"
      height="8"
      rounded
      :aria-label="$t('devices.bulk.progress', {done, total: entries.length})"
    />
    <p aria-live="polite">
      {{ $t('devices.bulk.progress', {done, total: entries.length}) }}
    </p>
    <v-alert
      v-if="stoppedBy"
      type="warning"
    >
      {{ $t(`devices.bulk.stopped.${stoppedBy}`) }}
    </v-alert>
    <ul>
      <li
        v-for="entry in sorted"
        :key="entry.id"
      >
        <span>
          {{ names.nameOf(entry.id) ?? entry.id }}
          <small
            v-if="entry.message"
            class="text-muted"
          >{{ entry.message }}</small>
        </span>
        <base-status-chip
          v-bind="STATES[entry.state]"
          :text="$t(`devices.bulk.state.${entry.state}`)"
        />
      </li>
    </ul>
  </div>
</template>

<script setup lang="ts">
/** Progress of useBulkRun: what was started, refused or is still open for each device. */
import {computed} from 'vue';
import type {BulkEntry} from '@/utils/bulkRun';
import {useDeviceNamesStore} from '@/stores/deviceNamesStore';

const STATES = {
  'failed': {tone: 'error'},
  'running': {tone: 'info', live: true},
  'waiting-approval': {tone: 'warning'},
  'waiting-window': {tone: 'warning'},
  'started': {tone: 'success'},
  'queued': {tone: 'neutral', icon: 'mdi-dots-horizontal'},
  'not-started': {tone: 'neutral'},
} as const;
const ORDER = Object.keys(STATES);

const props = defineProps<{entries: BulkEntry[], done: number, stoppedBy?: 'user' | 'failures'}>();
const names = useDeviceNamesStore();
// Refused devices first, they need attention
const sorted = computed(() => [...props.entries].sort((a, b) => ORDER.indexOf(a.state) - ORDER.indexOf(b.state)));
</script>

<style lang="scss">
.slm-bulk-run {
  display: grid;
  gap: 12px;

  ul { max-height: 40vh; padding: 0; overflow-y: auto; list-style: none; }
  li { display: flex; gap: 12px; align-items: center; justify-content: space-between; padding: 8px 0; border-bottom: 1px solid rgb(var(--v-theme-line)); }
  li small { display: block; }
}
</style>
