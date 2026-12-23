<template>
  <v-bottom-navigation
    class="slm-bottom"
    height="60"
    grow
  >
    <v-btn
      v-for="entry in entries"
      :key="entry.to"
      :to="entry.to"
      variant="text"
    >
      <v-icon :icon="entry.icon" />
      <span>{{ entry.title }}</span>
    </v-btn>
    <v-btn
      variant="text"
      @click="store.drawer = true"
    >
      <v-icon icon="mdi-dots-horizontal" />
      <span>{{ $t('shell.more') }}</span>
    </v-btn>
  </v-bottom-navigation>
</template>

<script setup lang="ts">
import {computed} from 'vue';
import {navItemPath} from '@/app/navigation';
import {useNavigation} from '@/app/useNavigation';
import {useStore} from '@/stores/store';

/** Entries of the menu that small screens reach with one tap. */
const IDS = ['dashboard', 'resources', 'service-instances', 'jobs'].map(id => `main-menu-button-${id}`);

const store = useStore();
const {items} = useNavigation();
const entries = computed(() => IDS
  .map(id => items.value.find(item => item.id === id))
  .filter(item => item !== undefined)
  .map(item => ({title: item.title, icon: item.icon, to: navItemPath(item) ?? '/'})));
</script>

<style lang="scss">
.slm-bottom.v-bottom-navigation {
  border-top: 1px solid rgb(var(--v-theme-line));
  box-shadow: none;

  .v-btn { min-width: 0; font-size: 13px; color: rgb(var(--v-theme-muted)); }
  .v-btn--active { color: rgb(var(--v-theme-secondary)); }
}
</style>
