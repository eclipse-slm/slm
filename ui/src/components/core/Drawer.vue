<template>
  <v-navigation-drawer
    id="core-navigation-drawer"
    v-model="drawer"
    class="slm-nav"
    theme="dark"
    :rail="rail"
    rail-width="64"
    width="244"
    :permanent="!mobile"
    :temporary="mobile"
  >
    <router-link
      to="/dashboard"
      class="slm-nav__logo"
      :aria-label="$t('drawer.section.dashboard.title')"
    >
      <img
        src="../../assets/img/fabos_logo_fabweiss.png"
        alt="FabOS"
      >
    </router-link>

    <nav
      ref="menu"
      :aria-label="$t('shell.menu')"
    >
      <div
        v-for="(section, s) in sections"
        :key="s"
      >
        <template
          v-for="(item, i) in section"
          :key="item.id ?? i"
        >
          <template v-if="item.divider">
            <h2
              v-if="item.title && !rail"
              class="slm-nav__group"
            >
              {{ item.title }}
            </h2>
            <v-divider
              v-else-if="i > 0 || s > 0"
              class="slm-nav__divider"
            />
          </template>

          <template v-else>
            <drawer-item
              :id="item.id"
              :icon="item.icon"
              :title="item.title"
              :to="navItemPath(item)"
              :active="isNavItemActive(item, route.path)"
              :rail="rail"
            />
            <div
              v-if="item.children && !rail && isNavItemActive(item, route.path)"
              class="slm-nav__children"
            >
              <drawer-item
                v-for="child in item.children.filter(entry => entry.visible)"
                :id="child.id"
                :key="child.id"
                :title="child.title"
                :to="navChildPath(item, child)"
                :active="isChildActive(item, child)"
              />
            </div>
          </template>
        </template>
      </div>
    </nav>

    <template
      v-if="!mobile"
      #append
    >
      <button
        type="button"
        class="slm-nav__item slm-nav__toggle"
        :title="collapseLabel"
        :aria-label="collapseLabel"
        :aria-expanded="!rail"
        @click="collapsed = !rail"
      >
        <v-icon :icon="rail ? 'mdi-chevron-double-right' : 'mdi-chevron-double-left'" />
        <span v-if="!rail">{{ $t('shell.collapse') }}</span>
      </button>
    </template>
  </v-navigation-drawer>
</template>

<script setup lang="ts">
import {computed, nextTick, ref, watch} from 'vue';
import {useRoute} from 'vue-router';
import {useI18n} from 'vue-i18n';
import {useStorage} from '@vueuse/core';
import DrawerItem from '@/components/core/DrawerItem.vue';
import {isNavItemActive, navChildPath, navItemPath, type ResolvedNavItem} from '@/app/navigation';
import {useNavigation} from '@/app/useNavigation';
import {useBreakpoints} from '@/app/useBreakpoints';
import {useStore} from '@/stores/store';

defineOptions({name: 'DashboardCoreDrawer'});

const route = useRoute();
const {t} = useI18n();
const store = useStore();
const {items} = useNavigation();
const {mobile, narrow} = useBreakpoints();
const sections = computed(() => [items.value.filter(item => !item.bottom), items.value.filter(item => item.bottom)]);

// Choice of the user; without one the menu is collapsed on narrow screens (tablets)
const collapsed = useStorage<boolean | null>('slm-nav-collapsed', null, undefined, {
  serializer: {read: value => JSON.parse(value), write: value => JSON.stringify(value)},
});
const rail = computed(() => !mobile.value && (collapsed.value ?? narrow.value));
const collapseLabel = computed(() => rail.value ? t('shell.expand') : t('shell.collapse'));

const drawer = computed({
  get: () => mobile.value ? Boolean(store.drawer) : true,
  set: value => {
    store.drawer = value;
  },
});

// The menu covers the page on small screens: start closed, close after a choice
watch([() => route.path, mobile], () => {
  store.drawer = false;
}, {immediate: true});

// With an open group the menu can be longer than the window
const menu = ref<HTMLElement>();
watch([() => route.path, items, menu], async () => {
  await nextTick();
  const active = menu.value?.querySelectorAll('[aria-current=page]');
  active?.[active.length - 1]?.scrollIntoView({block: 'nearest'});
}, {flush: 'post'});

function isChildActive(parent: ResolvedNavItem, child: ResolvedNavItem) {
  const path = navChildPath(parent, child);
  return route.path === path || route.path.startsWith(`${path}/`);
}
</script>

<style lang="scss">
/* A narrow bar in the colour of the menu, visible while the pointer or the focus is in the menu */
.slm-nav .v-navigation-drawer__content::-webkit-scrollbar { width: 10px; }
.slm-nav .v-navigation-drawer__content::-webkit-scrollbar-track { background: transparent; }
.slm-nav .v-navigation-drawer__content::-webkit-scrollbar-thumb {
  border: 3px solid transparent;
  border-radius: 5px;
  background: transparent content-box;
}
.slm-nav .v-navigation-drawer__content:is(:hover, :focus-within)::-webkit-scrollbar-thumb { background-color: rgb(255 255 255 / 30%); }
.slm-nav .v-navigation-drawer__content::-webkit-scrollbar-thumb:hover { background-color: rgb(255 255 255 / 50%); }

/* Firefox has no pseudo elements for it */
@supports not selector(::-webkit-scrollbar) {
  .slm-nav .v-navigation-drawer__content { scrollbar-width: thin; scrollbar-color: transparent transparent; }
  .slm-nav .v-navigation-drawer__content:is(:hover, :focus-within) { scrollbar-color: rgb(255 255 255 / 30%) transparent; }
}

.slm-nav.v-navigation-drawer {
  // Resolved outside of the menu: the menu itself always uses the dark theme
  background: var(--slm-navigation);
  color: #e3f1f8;
  border: 0;
}

.slm-nav {
  // The last entries stay at the lower end; the entries above scroll behind them if the window is too low for all.
  // With the group of an administrator open they are too high for that and scroll with the others.
  .v-navigation-drawer__content { display: flex; flex-direction: column; }

  nav {
    display: flex;
    flex: 1 0 auto;
    flex-direction: column;
    padding: 0 10px 4px;

    > :last-child:not(:first-child) {
      margin-top: auto;

      &:not(:has(.slm-nav__children)) {
        position: sticky;
        bottom: 0;
        background: var(--slm-navigation);
      }
    }

    // An entry that is scrolled into view does not end up behind the last ones
    > :first-child .slm-nav__item { scroll-margin-bottom: 100px; }
  }

  &__logo {
    display: block;
    flex: none;
    padding: 18px 20px 12px;
    overflow: hidden;

    img { display: block; height: 28px; }
  }

  &.v-navigation-drawer--rail &__logo {
    padding: 18px 12px 12px;

    img { width: 40px; object-fit: cover; object-position: 100% 0; }
  }

  &__group {
    margin: 0;
    padding: 14px 10px 4px;
    font-size: 13px;
    font-weight: 500;
    color: #a3c8da;
  }

  .slm-nav__divider { margin: 10px 8px; border-color: #ffffff2e; }

  &__item {
    display: flex;
    gap: 11px;
    align-items: center;
    width: 100%;
    min-height: 38px;
    padding: 8px 10px;
    margin-bottom: 1px;
    border-radius: 10px;
    color: inherit;
    font-size: 15px;
    font-weight: 500;
    text-align: left;
    text-decoration: none;
    transition: background-color 0.15s;

    .v-icon { font-size: 20px; opacity: 0.9; }

    &:hover { background: #ffffff14; }

    &--active { background: #ffffff24; color: #fff; }
    &--active .v-icon { color: #5cc9f5; opacity: 1; }
    &--rail { justify-content: center; }
  }

  &__children {
    margin: 2px 0 6px 20px;
    padding-left: 10px;
    border-left: 1px solid #ffffff2e;

    .slm-nav__item { min-height: 32px; padding: 5px 10px; font-size: 14px; font-weight: 400; }
  }

  &__toggle { margin: 8px 10px; width: calc(100% - 20px); color: #a3c8da; }
}
</style>
