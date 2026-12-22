<template>
  <v-card class="slm-empty">
    <span class="slm-card__icon"><v-icon :icon="icon" /></span>
    <h2>{{ title }}</h2>
    <p
      v-if="text"
      class="text-muted"
    >
      {{ text }}
    </p>
    <slot />
  </v-card>
</template>

<script setup lang="ts">
/** Shown instead of an empty list: what is missing and, as default slot, the next step. */
defineProps<{
  icon: string;
  title: string;
  text?: string;
}>();
</script>

<style lang="scss">
.slm-empty.v-card {
  display: grid;
  gap: 10px;
  justify-items: center;
  padding: 48px 20px;
  text-align: center;

  h2 { font-size: 17px; font-weight: 600; color: rgb(var(--v-theme-heading)); }
  p { max-width: 46ch; }
}
</style>
