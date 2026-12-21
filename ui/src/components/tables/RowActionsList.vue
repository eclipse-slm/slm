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
      <!-- A disabled item gets no pointer events, so the tooltip hangs on a wrapper around it -->
      <v-tooltip
        v-else
        :text="item.tooltip"
        :disabled="!item.tooltip"
        location="end"
      >
        <template #activator="{ props: tooltipProps }">
          <div v-bind="tooltipProps">
            <v-list-item
              :disabled="item.disabled"
              :title="item.title"
              :append-icon="item.children ? 'mdi-chevron-right' : undefined"
              @click.stop="item.children ? undefined : run(item)"
            >
              <!-- Text stays in the default colour; only the icon carries the colour of the entry -->
              <template
                v-if="item.icon"
                #prepend
              >
                <!-- Full opacity: the list's default dims icons so far that the colours can't be told apart -->
                <v-icon
                  :icon="item.icon"
                  :color="item.color"
                  style="opacity: 1"
                />
              </template>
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
          </div>
        </template>
      </v-tooltip>
    </template>
  </v-list>
</template>
