<template>
  <base-page-header
    :title="$t('notice.title')"
    :text="$t('notice.intro')"
  >
    <v-btn
      v-if="notificationStore.notifications_unread.length > 0"
      prepend-icon="mdi-email-open-outline"
      @click="notificationStore.markAllAsRead()"
    >
      {{ $t('notice.markAll') }}
    </v-btn>
  </base-page-header>

  <base-empty-state
    v-if="notificationStore.notifications.length === 0"
    icon="mdi-bell-outline"
    :title="$t('notice.empty')"
    :text="$t('notice.emptyText')"
  />

  <template v-else>
    <div class="notice-filter">
      <v-text-field
        v-model="search"
        :label="$t('notice.search')"
        prepend-inner-icon="mdi-magnify"
        density="compact"
        clearable
        hide-details
      />
      <v-chip-group
        v-model="filter"
        mandatory
        selected-class="text-secondary"
      >
        <v-chip
          v-for="key in ['all', 'unread', 'read']"
          :key="key"
          :value="key"
          filter
        >
          {{ $t(`notice.${key}`) }}
        </v-chip>
      </v-chip-group>
    </div>

    <base-empty-state
      v-if="entries.length === 0"
      icon="mdi-magnify-close"
      :title="$t('notice.noMatch')"
      :text="$t('notice.noMatchText')"
    >
      <v-btn @click="showAll">
        {{ $t('notice.showAll') }}
      </v-btn>
    </base-empty-state>

    <v-card v-else>
      <ul
        id="notificationsTable"
        class="notice-list"
      >
        <li
          v-for="entry in visible"
          :key="entry.id"
          :class="{'notice-list__unread': !entry.read}"
        >
          <span class="slm-card__icon"><v-icon :icon="entry.icon" /></span>
          <div class="notice-list__text">
            <router-link
              v-if="entry.link"
              :to="entry.link"
            >
              <b>{{ entry.text }}</b>
            </router-link>
            <b v-else>{{ entry.text }}</b>
            <small>{{ entry.about }}</small>
          </div>
          <base-status-chip
            v-if="!entry.read"
            tone="info"
            icon="mdi-email-outline"
            :text="$t('notice.unread')"
          />
        </li>
      </ul>
    </v-card>
    <v-pagination
      v-if="pages > 1"
      v-model="page"
      :length="pages"
      :total-visible="5"
      density="comfortable"
    />
  </template>
</template>

<script setup lang="ts">
import {computed, ref, watch} from 'vue';
import {useI18n} from 'vue-i18n';
import notificationLink from '@/customization/notificationLink';
import {useNotificationStore} from '@/stores/notificationStore';
import {formatJobDate} from '@/utils/jobStatus';
import NotificationTextGenerator from '@/utils/notificationTextGenerator';

const PAGE_SIZE = 25;

const ICONS: Record<string, string> = {
  JOBS: 'mdi-format-list-checks',
  RESOURCES: 'mdi-monitor',
  SERVICES: 'mdi-apps',
};

const {t} = useI18n();
const notificationStore = useNotificationStore();

const search = ref<string | null>('');
const filter = ref('all');
const page = ref(1);

const entries = computed(() => {
  const text = (search.value ?? '').trim().toLowerCase();
  return [...notificationStore.notifications]
    .filter(note => filter.value === 'all' || Boolean(note.read) === (filter.value === 'read'))
    .sort((a, b) => new Date(b.timestamp ?? 0).getTime() - new Date(a.timestamp ?? 0).getTime())
    .map(note => ({
      id: note.id,
      read: note.read,
      link: notificationLink(note),
      icon: ICONS[note.category ?? ''] ?? 'mdi-bell-outline',
      text: NotificationTextGenerator.generateLocalizedText(note as never, t),
      about: [readable(note.subCategory ?? note.category), formatJobDate(note.timestamp, false)].filter(Boolean).join(' · '),
    }))
    .filter(entry => `${entry.text} ${entry.about}`.toLowerCase().includes(text));
});
const pages = computed(() => Math.ceil(entries.value.length / PAGE_SIZE));
const visible = computed(() => entries.value.slice((page.value - 1) * PAGE_SIZE, page.value * PAGE_SIZE));

watch([search, filter], () => {
  page.value = 1;
});

/** FIRMWARE_UPDATE -> Firmware update */
function readable(name?: string): string {
  const text = (name ?? '').replaceAll('_', ' ').toLowerCase();
  return text.charAt(0).toUpperCase() + text.slice(1);
}

function showAll() {
  search.value = '';
  filter.value = 'all';
}
</script>

<style scoped lang="scss">
.notice-filter {
  display: grid;
  gap: 8px 16px;
  align-items: center;
  grid-template-columns: repeat(auto-fit, minmax(min(280px, 100%), 380px));
}

.notice-list {
  margin: 0;
  padding: 0;
  list-style: none;

  li {
    display: flex;
    gap: 14px;
    align-items: center;
    padding: 12px 18px;
  }

  li + li { border-top: 1px solid rgb(var(--v-theme-line)); }

  &__text { flex: 1; min-width: 0; overflow-wrap: anywhere; }
  &__text b { display: block; font-weight: 500; }
  &__text small { font-size: 13px; color: rgb(var(--v-theme-muted)); }
  &__unread b { font-weight: 600; color: rgb(var(--v-theme-heading)); }
}
</style>
