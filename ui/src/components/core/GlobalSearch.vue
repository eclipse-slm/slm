<template>
  <v-dialog
    v-model="open"
    width="560"
    location="top"
    class="slm-palette"
    @after-enter="input?.focus()"
  >
    <v-card>
      <v-text-field
        id="global-search-input"
        ref="input"
        v-model="query"
        class="ma-3"
        prepend-inner-icon="mdi-magnify"
        hide-details
        autofocus
        :placeholder="$t('shell.searchPlaceholder')"
        :aria-label="$t('shell.search')"
        @keydown.down.prevent="move(1)"
        @keydown.up.prevent="move(-1)"
        @keydown.enter.prevent="go(hits[selected])"
      />
      <v-list
        class="slm-palette__list"
        density="compact"
      >
        <template
          v-for="group in groups"
          :key="group.title"
        >
          <v-list-subheader>{{ group.title }}</v-list-subheader>
          <v-list-item
            v-for="hit in group.hits"
            :key="hit.to + hit.title"
            :active="hits[selected] === hit"
            :prepend-icon="hit.icon"
            :title="hit.title"
            :subtitle="hit.subtitle"
            @click="go(hit)"
          />
        </template>
        <p
          v-if="hits.length === 0"
          class="pa-4 text-muted"
        >
          {{ $t('shell.searchEmpty') }}
        </p>
      </v-list>
    </v-card>
  </v-dialog>
</template>

<script setup lang="ts">
import {computed, ref, watch} from 'vue';
import {useRouter} from 'vue-router';
import {useI18n} from 'vue-i18n';
import {navChildPath, navItemPath} from '@/app/navigation';
import {useNavigation} from '@/app/useNavigation';
import {useDeviceSearch} from '@/utils/deviceSearch';
import {useServiceInstancesStore} from '@/stores/serviceInstancesStore';
import {useServiceOfferingsStore} from '@/stores/serviceOfferingsStore';

interface Hit {
  title: string;
  subtitle?: string;
  icon?: string;
  to: string;
}

const MAX_HITS = 5;

const open = defineModel<boolean>({default: false});
const router = useRouter();
const {t} = useI18n();
const {items} = useNavigation();
const serviceInstancesStore = useServiceInstancesStore();
const serviceOfferingsStore = useServiceOfferingsStore();

const input = ref<{focus: () => void} | null>(null);
const query = ref('');
const selected = ref(0);
const {devices} = useDeviceSearch(query, MAX_HITS);

const pages = computed<Hit[]>(() => items.value.filter(item => !item.divider).flatMap(item => [
  {title: item.title ?? '', icon: item.icon, to: navItemPath(item) ?? '/'},
  ...(item.children ?? []).filter(child => child.visible).map(child => ({
    title: child.title ?? '',
    subtitle: item.title,
    icon: child.icon,
    to: navChildPath(item, child),
  })),
]));

const matches = (...values: (string | null | undefined)[]) => {
  const text = query.value.trim().toLowerCase();
  return values.some(value => value?.toLowerCase().includes(text));
};

const groups = computed(() => {
  const result = [{
    title: t('shell.searchPages'),
    hits: pages.value.filter(page => matches(page.title, page.subtitle)).slice(0, query.value.trim() ? MAX_HITS : 8),
  }];
  if (query.value.trim()) {
    result.push({
      title: t('shell.searchDevices'),
      hits: devices.value.map(device => ({
        title: device.hostname ?? device.id,
        subtitle: device.ip ?? undefined,
        icon: 'mdi-monitor',
        to: `/resources/instances/${device.id}`,
      })),
    }, {
      title: t('shell.searchServices'),
      hits: (serviceInstancesStore.services ?? [])
        .filter(service => matches(service.metaData?.service_name, service.id))
        .slice(0, MAX_HITS)
        .map(service => ({
          title: service.metaData?.service_name ?? service.id,
          subtitle: service.id,
          icon: 'mdi-apps',
          to: `/services/instances?service=${service.id}`,
        })),
    }, {
      title: t('shell.searchCatalog'),
      hits: (serviceOfferingsStore.serviceOfferings ?? [])
        .filter(offering => matches(offering.name))
        .slice(0, MAX_HITS)
        .map(offering => ({
          title: offering.name,
          icon: 'mdi-storefront-outline',
          to: `/services/offerings/${offering.id}`,
        })),
    });
  }
  return result.filter(group => group.hits.length > 0);
});

const hits = computed<Hit[]>(() => groups.value.flatMap(group => group.hits));

watch(hits, () => {
  selected.value = 0;
});
watch(open, () => {
  query.value = '';
});

function move(step: number) {
  if (hits.value.length > 0) {
    selected.value = (selected.value + step + hits.value.length) % hits.value.length;
  }
}

function go(hit?: Hit) {
  if (hit) {
    open.value = false;
    router.push(hit.to);
  }
}
</script>

<style lang="scss">
.slm-palette {
  > .v-overlay__content { margin-top: 12vh; }

  > .v-overlay__scrim { backdrop-filter: blur(5px); }

  &__list { max-height: 50vh; overflow-y: auto; }
}
</style>
