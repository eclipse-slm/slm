<template>
  <div>
    <router-link
      v-if="back"
      :to="back.to"
      class="slm-back"
    >
      <v-icon
        icon="mdi-arrow-left"
        size="18"
      />
      {{ back.title }}
    </router-link>
    <div class="slm-page-header">
      <div class="slm-page-header__text">
        <h1>
          {{ title }}
          <slot name="status" />
        </h1>
        <p v-if="text || $slots.text">
          <slot name="text">
            {{ text }}
          </slot>
        </p>
      </div>
      <slot />
    </div>
  </div>
</template>

<script setup lang="ts">
/** Title of a page with a short text, the way back to the list and, as default slot, the actions of the page. */
defineProps<{
  title: string;
  text?: string;
  back?: {title: string, to: string};
}>();
</script>

<style lang="scss">
.slm-page-header {
  display: flex;
  flex-wrap: wrap;
  gap: 12px;
  align-items: flex-end;

  &__text { flex: 1 1 280px; min-width: 0; }
  > .v-btn--icon { width: 36px; height: 36px; }

  h1 {
    display: flex;
    flex-wrap: wrap;
    gap: 6px 12px;
    align-items: center;
    font-size: 28px;
    font-weight: 600;
    line-height: 1.15;
    letter-spacing: -0.02em;
    color: rgb(var(--v-theme-heading));
    overflow-wrap: anywhere;
  }

  p { margin-top: 3px; color: rgb(var(--v-theme-muted)); }

  @media (max-width: 760px) {
    h1 { font-size: 24px; }
  }
}

.slm-back {
  display: inline-flex;
  gap: 6px;
  align-items: center;
  min-height: 32px;
  font-weight: 500;
  color: rgb(var(--v-theme-secondary));
  text-decoration: none;
}
</style>
