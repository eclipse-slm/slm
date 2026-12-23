<template>
  <v-card
    class="slm-card"
    :class="{'slm-card--plain': !hasHeading}"
  >
    <header
      v-if="hasHeading"
      class="slm-card__heading"
    >
      <v-avatar
        v-if="avatar"
        size="46"
        :image="avatar"
      />
      <span
        v-else-if="icon"
        class="slm-card__icon"
      >
        <v-icon :icon="icon" />
      </span>

      <div class="slm-card__title">
        <slot name="heading">
          <slot name="image" />
          <h2 v-if="title">
            {{ title }}
          </h2>
        </slot>
        <p
          v-if="text"
          class="text-muted"
        >
          {{ text }}
        </p>
      </div>

      <slot name="after-heading" />
    </header>

    <div class="slm-card__body">
      <slot />
    </div>

    <template v-if="$slots.actions">
      <v-divider />
      <v-card-actions>
        <slot name="actions" />
      </v-card-actions>
    </template>
  </v-card>
</template>

<script>
/** Card with an optional title row. `color` and `image` are accepted for compatibility, the title row has no colour. */
export default {
  name: 'MaterialCard',

  props: {
    avatar: {
      type: String,
      default: '',
    },
    color: {
      type: String,
      default: null,
    },
    icon: {
      type: String,
      default: undefined,
    },
    image: {
      type: Boolean,
      default: false,
    },
    text: {
      type: String,
      default: '',
    },
    title: {
      type: String,
      default: '',
    },
  },

  computed: {
    hasHeading() {
      return Boolean(this.$slots.heading || this.$slots.image || this.$slots['after-heading']
        || this.title || this.icon || this.avatar || this.text)
    },
  },
}
</script>

<style lang="scss">
.slm-card {
  & + & { margin-top: var(--slm-gap); }

  // These grids have their own gap
  .slm-page > & + &,
  .slm-two > & + & { margin-top: 0; }

  &__heading {
    display: flex;
    flex-wrap: wrap;
    gap: 12px;
    align-items: center;
    padding: 14px 18px;
    border-bottom: 1px solid rgb(var(--v-theme-line));

    h2 { font-size: 17px; font-weight: 600; line-height: 1.35; color: rgb(var(--v-theme-heading)); }
  }

  &__title { flex: 1 1 200px; min-width: 0; color: rgb(var(--v-theme-heading)); }

  &__icon {
    display: grid;
    place-items: center;
    width: 36px;
    height: 36px;
    border-radius: 10px;
    background: rgb(var(--v-theme-active));
    color: rgb(var(--v-theme-secondary));
  }

  &__body { padding: 14px 18px; }

  // Tables use the full width of the card
  &__body > .v-table,
  &__body > .v-data-table { width: calc(100% + 36px); max-width: none; margin: -14px -18px; }
}
</style>
