<script setup lang="ts">
import {computed, ref, watch} from "vue";
import type {RowAction} from "@/components/tables/rowActions";
import RowActionsList from "@/components/tables/RowActionsList.vue";

/**
 * "⋮" button for the actions column of a table: one narrow icon button that opens the actions of the row as a menu,
 * instead of one button per action. Use it for every table with more than one action per row.
 *
 * Clicks are stopped, so the row's own click handler (select, expand) does not fire. Entries can have children
 * (submenu), see RowAction.
 */
const props = withDefaults(defineProps<{
  items: RowAction[];
  tooltip?: string;
}>(), {tooltip: 'Actions'});

const emit = defineEmits<{ (e: 'opened'): void }>();

const open = ref(false);
// lets the caller load data the entries need only when the menu is actually opened
watch(open, (isOpen) => {
  if (isOpen) emit('opened');
});
const hasEntries = computed(() => props.items.some(item => !item.hidden && !item.header && !item.divider));
</script>

<template>
  <v-menu
    v-model="open"
    location="bottom end"
  >
    <template #activator="{ props: menuProps }">
      <v-btn
        v-bind="menuProps"
        icon="mdi-dots-vertical"
        variant="text"
        size="small"
        density="comfortable"
        class="row-actions-btn"
        :disabled="!hasEntries"
        :title="tooltip"
        :aria-label="tooltip"
        @click.stop="menuProps.onClick?.($event)"
      />
    </template>
    <RowActionsList
      :items="items"
      @done="open = false"
    />
  </v-menu>
</template>
