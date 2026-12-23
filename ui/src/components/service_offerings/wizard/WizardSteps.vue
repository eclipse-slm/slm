<template>
  <ol class="slm-wizard-steps">
    <li
      v-for="(step, index) in steps"
      :key="step"
      :class="{current: index + 1 === current, done: index + 1 < current}"
      :aria-current="index + 1 === current ? 'step' : undefined"
    >
      <span>
        <v-icon
          v-if="index + 1 < current"
          icon="mdi-check"
          size="16"
        />
        <template v-else>{{ index + 1 }}</template>
      </span>
      <strong>{{ step }}</strong>
    </li>
  </ol>
</template>

<script setup lang="ts">
/** Steps of a wizard; `current` starts at 1. */
defineProps<{steps: string[], current: number}>();
</script>

<style lang="scss">
.slm-wizard-steps {
  display: flex;
  gap: 10px 28px;
  margin: 0;
  padding: 0;
  list-style: none;

  li { display: flex; gap: 10px; align-items: center; color: rgb(var(--v-theme-muted)); }
  strong { font-weight: 500; }

  li > span {
    display: grid;
    flex: none;
    place-items: center;
    width: 28px;
    height: 28px;
    border-radius: 50%;
    background: rgb(var(--v-theme-soft));
    font-size: 13px;
    font-weight: 600;
  }

  .current { color: rgb(var(--v-theme-heading)); }
  .current > span { background: rgb(var(--v-theme-primary)); color: rgb(var(--v-theme-on-primary)); }
  .done > span { background: rgb(var(--v-theme-success-soft)); color: rgb(var(--v-theme-success)); }
}

@media (max-width: 760px) {
  // Only the current step is named
  .slm-wizard-steps { gap: 12px; }
  .slm-wizard-steps li:not(.current) strong { position: absolute; width: 1px; height: 1px; overflow: hidden; clip-path: inset(50%); }
}
</style>
