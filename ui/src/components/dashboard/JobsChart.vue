<template>
  <v-card class="slm-chart pa-5">
    <header>
      <h2>{{ $t('dashboard.chart') }}</h2>
      <span class="slm-chart__legend">
        <span><i class="bg-chart-1" />{{ $t('dashboard.succeeded') }}</span>
        <span><i class="bg-chart-2" />{{ $t('dashboard.failed') }}</span>
      </span>
    </header>
    <ol>
      <li
        v-for="day in days"
        :key="day.date.toISOString()"
        tabindex="0"
        :aria-label="label(day)"
      >
        <v-tooltip
          activator="parent"
          location="top"
          :text="label(day)"
        />
        <span
          class="slm-chart__bar"
          aria-hidden="true"
        >
          <i
            v-if="day.failed"
            class="bg-chart-2"
            :style="{height: height(day.failed)}"
          />
          <i
            v-if="day.succeeded"
            class="bg-chart-1"
            :style="{height: height(day.succeeded)}"
          />
        </span>
        <span aria-hidden="true">{{ $d(day.date, {weekday: 'short'}) }}</span>
      </li>
    </ol>
  </v-card>
</template>

<script setup lang="ts">
import {computed} from 'vue';
import {useI18n} from 'vue-i18n';
import type {JobDay} from '@/components/dashboard/dashboard';

const props = defineProps<{days: JobDay[]}>();
const {t, n, d} = useI18n();
const max = computed(() => Math.max(1, ...props.days.map(({succeeded, failed}) => succeeded + failed)));
const height = (count: number) => `max(3px, ${count / max.value * 100}%)`;
const label = ({date, succeeded, failed}: JobDay) =>
  `${d(date, {weekday: 'long', day: 'numeric', month: 'long'})}: ${n(succeeded)} ${t('dashboard.succeeded')}, ${n(failed)} ${t('dashboard.failed')}`;
</script>

<style lang="scss">
.slm-chart {
  header { display: flex; flex-wrap: wrap; gap: 6px 16px; align-items: center; justify-content: space-between; }
  h2 { font-size: 17px; font-weight: 600; color: rgb(var(--v-theme-heading)); }

  &__legend { display: flex; gap: 14px; font-size: 13px; color: rgb(var(--v-theme-muted)); }
  &__legend i { display: inline-block; width: 10px; height: 10px; margin-right: 6px; border-radius: 3px; }

  ol { display: flex; gap: 6px; padding: 0; margin: 16px 0 0; list-style: none; }
  li { display: grid; flex: 1; gap: 6px; justify-items: center; font-size: 13px; color: rgb(var(--v-theme-muted)); }

  &__bar { display: flex; flex-direction: column; gap: 2px; justify-content: flex-end; width: min(28px, 70%); height: 120px; border-bottom: 1px solid rgb(var(--v-theme-line)); }
  &__bar i:first-child { border-radius: 4px 4px 0 0; }
}
</style>
