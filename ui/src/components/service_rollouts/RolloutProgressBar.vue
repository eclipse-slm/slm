<template>
  <div class="rollout-progress">
    <div
      class="rollout-progress__bar"
      role="img"
      :aria-label="t('ServiceRollouts.progressDetail', {...progress})"
      :title="t('ServiceRollouts.progressDetail', {...progress})"
    >
      <i
        class="bg-success"
        :style="{width: share(progress.succeeded + progress.skipped)}"
      />
      <i
        class="bg-error"
        :style="{width: share(progress.failed)}"
      />
    </div>
    <span class="text-muted">
      {{ t('ServiceRollouts.progress', {done: progress.done, total: progress.total}) }}
      <span
        v-if="progress.failed > 0"
        class="text-error"
      >· {{ t('rollouts.failed', {n: progress.failed}) }}</span>
      <template v-if="progress.waiting > 0">
        · {{ t('rollouts.waiting', {n: progress.waiting}) }}
      </template>
      <template v-if="rollout.hiddenTargets">
        · {{ t('ServiceRollouts.hiddenTargetsShort', {n: rollout.hiddenTargets}) }}
      </template>
    </span>
  </div>
</template>

<script setup lang="ts">
import {computed} from "vue";
import {useI18n} from "vue-i18n";
import type {ServiceRollout} from "@/api/service-management/client";
import {rolloutProgress} from "@/components/service_rollouts/serviceRollouts";

/** Finished and failed targets as bar with numbers. */
const props = defineProps<{ rollout: ServiceRollout }>();

const {t} = useI18n();
const progress = computed(() => rolloutProgress(props.rollout));
const share = (n: number) => `${progress.value.total ? 100 * n / progress.value.total : 0}%`;
</script>

<style lang="scss">
.rollout-progress {
  min-width: 150px;
  font-size: 13px;

  &__bar {
    display: flex;
    height: 8px;
    margin-bottom: 4px;
    overflow: hidden;
    border-radius: 8px;
    background: rgb(var(--v-theme-line));

    i { transition: width 0.4s; }
  }
}
</style>
