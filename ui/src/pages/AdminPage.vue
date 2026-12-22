<template>
  <base-page-header
    :title="$t('admin.title')"
    :text="$t('admin.intro')"
  />
  <div class="slm-tiles">
    <v-card
      v-for="page in pages"
      :key="page.to"
      :to="`/admin/${page.to}`"
      class="slm-lift admin-tile"
    >
      <span class="slm-card__icon"><v-icon :icon="page.icon" /></span>
      <div>
        <h2>{{ page.title }}</h2>
        <p
          v-if="$te(`admin.tile.${page.to}`)"
          class="text-muted"
        >
          {{ $t(`admin.tile.${page.to}`) }}
        </p>
      </div>
    </v-card>
  </div>
</template>

<script setup lang="ts">
import {computed} from 'vue';
import {useNavigation} from '@/app/useNavigation';

// The pages of the menu, so pages added by a customization show up here as well
const {items} = useNavigation();
const pages = computed(() => items.value.find(item => item.group === '/admin')?.children?.filter(page => page.visible) ?? []);
</script>

<style scoped>
.admin-tile {
  display: flex;
  gap: 14px;
  align-items: flex-start;
  padding: 18px;
}

.admin-tile .slm-card__icon { flex: none; }

.admin-tile h2 {
  margin: 0;
  font-size: 16px;
  font-weight: 600;
  line-height: 1.35;
  color: rgb(var(--v-theme-heading));
}

.admin-tile p { margin: 3px 0 0; font-size: 14px; }
</style>
