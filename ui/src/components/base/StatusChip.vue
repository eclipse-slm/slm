<template>
  <span
    class="slm-status"
    :class="`slm-status--${tone}`"
  >
    <span
      v-if="live"
      class="slm-status__live"
    />
    <v-icon
      v-else
      :icon="icon ?? ICONS[tone]"
      size="15"
    />
    <slot>{{ text }}</slot>
  </span>
</template>

<script setup lang="ts">
/** State of an object: always icon plus text, the colour alone carries no information. */
type Tone = 'success' | 'warning' | 'error' | 'info' | 'neutral';

const ICONS: Record<Tone, string> = {
  success: 'mdi-check',
  warning: 'mdi-clock-outline',
  error: 'mdi-alert-circle-outline',
  info: 'mdi-information-outline',
  neutral: 'mdi-minus',
};

withDefaults(defineProps<{
  tone?: Tone;
  text?: string;
  icon?: string;
  /** Pulsing dot instead of the icon, for something that is running right now. */
  live?: boolean;
}>(), {tone: 'neutral', text: undefined, icon: undefined, live: false});
</script>

<style lang="scss">
.slm-status {
  display: inline-flex;
  gap: 6px;
  align-items: center;
  padding: 2px 10px;
  border-radius: 20px;
  font-size: 13px;
  font-weight: 500;
  line-height: 1.5;
  letter-spacing: normal;
  white-space: nowrap;
  background: rgb(var(--v-theme-soft));
  color: rgb(var(--v-theme-muted));

  &--success { background: rgb(var(--v-theme-success-soft)); color: rgb(var(--v-theme-success)); }
  &--warning { background: rgb(var(--v-theme-warning-soft)); color: rgb(var(--v-theme-warning)); }
  &--error { background: rgb(var(--v-theme-error-soft)); color: rgb(var(--v-theme-error)); }
  &--info { background: rgb(var(--v-theme-active)); color: rgb(var(--v-theme-secondary)); }

  &__live {
    width: 8px;
    height: 8px;
    border-radius: 50%;
    background: currentColor;
    animation: slm-pulse 1.4s infinite;
  }

  @keyframes slm-pulse {
    50% { opacity: 0.25; }
  }
}
</style>
