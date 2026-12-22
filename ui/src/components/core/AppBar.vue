<template>
  <v-app-bar
    id="app-bar"
    class="slm-bar"
    flat
    height="60"
  >
    <v-btn
      v-if="mobile"
      variant="text"
      icon="mdi-menu"
      :aria-label="$t('shell.menu')"
      @click="store.drawer = !store.drawer"
    />

    <button
      id="global-search-button"
      type="button"
      class="slm-search"
      @click="searchOpen = true"
    >
      <v-icon
        icon="mdi-magnify"
        size="20"
      />
      <span>{{ $t('shell.search') }}</span>
      <kbd v-if="!mobile">{{ shortcut }}</kbd>
    </button>

    <v-spacer />

    <v-btn
      v-if="envStore.docsUrl && !mobile"
      id="docs-button"
      variant="text"
      icon="mdi-book-open-variant-outline"
      :href="envStore.docsUrl"
      target="_blank"
      rel="noopener"
      :title="$t('shell.docs')"
      :aria-label="$t('shell.docs')"
    />

    <v-btn
      class="notification-btn"
      variant="text"
      icon
      to="/notifications"
      :title="$t('shell.notifications')"
      :aria-label="$t('shell.notifications')"
    >
      <v-badge
        :model-value="unread > 0"
        color="error"
        :content="unread > 99 ? '99+' : unread"
      >
        <v-icon icon="mdi-bell-outline" />
      </v-badge>
    </v-btn>

    <v-menu
      location="bottom end"
      :close-on-content-click="false"
    >
      <template #activator="{ props }">
        <v-btn
          v-bind="props"
          id="user-menu-button"
          variant="text"
          icon="mdi-account-circle-outline"
          :title="$t('shell.account')"
          :aria-label="$t('shell.account')"
        />
      </template>

      <v-list width="260">
        <v-list-item
          id="edit-button"
          prepend-icon="mdi-account-outline"
          :title="$t('shell.profile')"
          to="/user"
        />
        <v-list-item
          v-if="envStore.docsUrl && mobile"
          prepend-icon="mdi-book-open-variant-outline"
          :title="$t('shell.docs')"
          :href="envStore.docsUrl"
          target="_blank"
          rel="noopener"
        />
        <v-divider class="my-2" />
        <v-list-subheader>{{ $t('shell.appearance') }}</v-list-subheader>
        <v-list-item
          v-for="option in THEME_OPTIONS"
          :id="`theme-${option.value}`"
          :key="option.value"
          :prepend-icon="option.icon"
          :append-icon="themePreference === option.value ? 'mdi-check' : undefined"
          :title="$t(`shell.${option.value}`)"
          :aria-pressed="themePreference === option.value"
          @click="themePreference = option.value"
        />
        <v-divider class="my-2" />
        <v-list-item
          id="logout-button"
          prepend-icon="mdi-logout"
          :title="$t('shell.logout')"
          @click="globals.$keycloak.logoutFn()"
        />
      </v-list>
    </v-menu>
  </v-app-bar>

  <global-search v-model="searchOpen" />
</template>

<script setup lang="ts">
import {computed, ref} from 'vue';
import {useEventListener} from '@vueuse/core';
import GlobalSearch from '@/components/core/GlobalSearch.vue';
import {globals} from '@/app/appInstance';
import {useBreakpoints} from '@/app/useBreakpoints';
import {useEnvStore} from '@/stores/environmentStore';
import {useNotificationStore} from '@/stores/notificationStore';
import {useStore} from '@/stores/store';
import {themePreference, type ThemePreference} from '@/utils/themePreference';

const THEME_OPTIONS: {value: ThemePreference, icon: string}[] = [
  {value: 'system', icon: 'mdi-monitor'},
  {value: 'light', icon: 'mdi-white-balance-sunny'},
  {value: 'dark', icon: 'mdi-weather-night'},
];

const store = useStore();
const envStore = useEnvStore();
const notificationStore = useNotificationStore();
const {mobile} = useBreakpoints();

const unread = computed(() => notificationStore.notifications_unread?.length ?? 0);
const shortcut = /Mac|iPhone|iPad/.test(navigator.userAgent) ? '⌘ K' : 'Ctrl K';
const searchOpen = ref(false);

useEventListener(window, 'keydown', (event: KeyboardEvent) => {
  if ((event.ctrlKey || event.metaKey) && event.key.toLowerCase() === 'k') {
    event.preventDefault();
    searchOpen.value = true;
  }
});
</script>

<style lang="scss">
.slm-bar.v-app-bar {
  background: rgb(var(--v-theme-surface));
  border-bottom: 1px solid rgb(var(--v-theme-line));

  .v-toolbar__content { padding: 0 16px; }
}

.slm-bar button.slm-search {
  display: flex;
  gap: 8px;
  align-items: center;
  width: min(340px, 100%);
  margin-left: 8px;
  padding: 7px 12px;
  border: 1px solid rgb(var(--v-theme-line));
  border-radius: 10px;
  color: rgb(var(--v-theme-muted));
  text-align: left;

  &:hover { border-color: rgb(var(--v-theme-accent)); }

  kbd { margin-left: auto; font-size: 13px; }
}
</style>
