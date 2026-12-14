<script setup lang="ts">
import type {RowAction} from "@/components/tables/rowActions";

defineProps<{ items: RowAction[] }>();
const emit = defineEmits<{ (e: 'done'): void }>();

const visible = (items: RowAction[]) => items.filter(item => !item.hidden);

const run = (item: RowAction) => {
  item.onClick?.();
  emit('done');
};
</script>

<template>
  <v-list density="compact">
    <template
      v-for="(item, index) in visible(items)"
      :key="item.key ?? index"
    >
      <v-divider v-if="item.divider" />
      <v-list-subheader v-else-if="item.header">
        {{ item.title }}
      </v-list-subheader>
      <v-list-item
        v-else
        :disabled="item.disabled"
        :prepend-icon="item.icon"
        :base-color="item.color"
        :title="item.title"
        :append-icon="item.children ? 'mdi-chevron-right' : item.appendIcon"
        @click.stop="item.children ? undefined : run(item)"
      >
        <!-- Submenu opens beside the item; its entries close the whole menu through 'done' -->
        <v-menu
          v-if="item.children"
          activator="parent"
          submenu
          open-on-hover
          location="start top"
        >
          <RowActionsList
            :items="item.children"
            @done="emit('done')"
          />
        </v-menu>
      </v-list-item>
    </template>
  </v-list>
</template>
