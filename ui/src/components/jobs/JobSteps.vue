<template>
  <base-material-card>
    <ol class="job-steps">
      <li
        v-for="(step, index) in visible"
        :key="index"
        :class="`job-steps__item job-steps__item--${step.state}`"
      >
        <span class="job-steps__dot">
          <v-icon
            v-if="ICONS[step.state]"
            :icon="ICONS[step.state]"
            size="14"
          />
        </span>
        <div class="job-steps__text">
          <b>{{ step.name }}</b>
          <small>{{ $t(`jobs.step.${step.state}`) }}</small>
          <pre
            v-if="step.output"
            class="mono job-steps__output"
          >{{ step.output }}</pre>
        </div>
      </li>
    </ol>
    <v-btn
      v-if="skipped > 0"
      variant="text"
      size="small"
      class="mt-2"
      @click="showSkipped = !showSkipped"
    >
      {{ showSkipped ? $t('jobs.step.hideSkipped') : $t('jobs.step.showSkipped', {count: skipped}, skipped) }}
    </v-btn>
  </base-material-card>
</template>

<script setup lang="ts">
import {computed, ref} from 'vue';
import type {JobStep, JobStepState} from '@/utils/jobSteps';

const props = defineProps<{ steps: JobStep[] }>();

const ICONS: Partial<Record<JobStepState, string>> = {
  done: 'mdi-check',
  failed: 'mdi-close',
  skipped: 'mdi-minus',
  stopped: 'mdi-stop',
};

// Playbooks skip many tasks that do not apply to the device
const showSkipped = ref(false);
const skipped = computed(() => props.steps.filter(step => step.state === 'skipped').length);
const visible = computed(() => showSkipped.value ? props.steps : props.steps.filter(step => step.state !== 'skipped'));
</script>

<style scoped lang="scss">
.job-steps {
  margin: 0;
  padding: 0;
  list-style: none;

  &__item {
    position: relative;
    display: flex;
    gap: 14px;
    padding-bottom: 18px;

    // Line to the next step
    &:not(:last-child)::before {
      content: '';
      position: absolute;
      top: 26px;
      bottom: 0;
      left: 12px;
      width: 2px;
      background: rgb(var(--v-theme-line));
    }

    &:last-child { padding-bottom: 0; }
  }

  &__dot {
    display: grid;
    flex: none;
    place-items: center;
    width: 26px;
    height: 26px;
    border: 2px solid rgb(var(--v-theme-line));
    border-radius: 50%;
    color: rgb(var(--v-theme-muted));
    background: rgb(var(--v-theme-surface));
  }

  &__text { flex: 1; min-width: 0; }

  b { display: block; font-weight: 500; overflow-wrap: anywhere; }
  small { font-size: 13px; color: rgb(var(--v-theme-muted)); }

  &__output {
    max-height: 200px;
    margin-top: 6px;
    padding: 10px 12px;
    overflow: auto;
    border-radius: 8px;
    background: rgb(var(--v-theme-soft));
    white-space: pre-wrap;
    overflow-wrap: anywhere;
  }

  &__item--done &__dot {
    border-color: transparent;
    background: rgb(var(--v-theme-success-soft));
    color: rgb(var(--v-theme-success));
  }

  &__item--failed &__dot {
    border-color: transparent;
    background: rgb(var(--v-theme-error-soft));
    color: rgb(var(--v-theme-error));
  }

  &__item--failed small { color: rgb(var(--v-theme-error)); }

  &__item--running &__dot {
    border-color: rgb(var(--v-theme-accent));
    border-top-color: transparent;
    animation: job-step-turn 1s linear infinite;
  }
}

@keyframes job-step-turn {
  to { transform: rotate(360deg); }
}
</style>
