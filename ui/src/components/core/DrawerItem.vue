<template>
  <router-link
    :to="to ?? '/'"
    class="slm-nav__item"
    :class="{'slm-nav__item--active': active, 'slm-nav__item--rail': rail}"
    :aria-current="active ? 'page' : undefined"
    :title="rail ? title : undefined"
    :aria-label="rail ? title : undefined"
  >
    <v-icon
      v-if="icon"
      :icon="icon"
    />
    <span v-if="!rail">{{ title }}</span>
  </router-link>
</template>

<script setup lang="ts">
defineProps<{
  icon?: string;
  title?: string;
  to?: string;
  active?: boolean;
  rail?: boolean;
}>();
</script>
