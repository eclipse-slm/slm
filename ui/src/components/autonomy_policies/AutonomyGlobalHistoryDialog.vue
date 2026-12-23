<template>
  <v-dialog
    :model-value="modelValue"
    max-width="900"
    @update:model-value="emit('update:modelValue', $event)"
  >
    <v-card data-testid="autonomy-global-history">
      <v-card-title>{{ t(`${prefix}.global.historyTitle`) }}</v-card-title>
      <v-card-text>
        <v-data-table
          class="slm-stack"
          :headers="headers"
          :cell-props="stackedCells"
          :hide-default-footer="entries.length <= 10"
          :items="entries"
          :loading="loading"
          :sort-by="[{key: 'timestamp', order: 'desc'}]"
          item-value="id"
          density="compact"
        >
          <template #item.timestamp="{ item }">
            {{ formatDateTime(item.timestamp) }}
          </template>
          <template #no-data>
            {{ t(`${prefix}.audit.empty`) }}
          </template>
        </v-data-table>
      </v-card-text>
      <v-card-actions>
        <v-spacer />
        <v-btn @click="emit('update:modelValue', false)">
          {{ t(`${prefix}.global.close`) }}
        </v-btn>
      </v-card-actions>
    </v-card>
  </v-dialog>
</template>

<script setup lang="ts">
import {computed, ref, watch} from "vue";
import {useI18n} from "vue-i18n";
import type {AutonomyAuditEntry} from "@/api/service-management/client";
import {GLOBAL_AUTONOMY_LEVEL_ID, useAutonomyPoliciesStore} from "@/stores/autonomyPoliciesStore";
import {formatDateTime} from "@/utils/dateUtils";
import {stackedCells} from "@/utils/stackedCells";

const props = defineProps<{ modelValue: boolean }>();
const emit = defineEmits<{ (e: 'update:modelValue', value: boolean): void }>();

const {t} = useI18n();
const prefix = 'drawer.section.services.autonomyPolicies';
const store = useAutonomyPoliciesStore();

const entries = ref<AutonomyAuditEntry[]>([]);
const loading = ref(false);

const headers = computed(() => [
    {title: t(`${prefix}.audit.column.timestamp`), key: 'timestamp'},
    {title: t(`${prefix}.audit.column.actor`), key: 'actor'},
    {title: t(`${prefix}.audit.column.details`), key: 'details', sortable: false},
]);

watch(() => props.modelValue, async open => {
    if (!open) return;
    loading.value = true;
    try {
        entries.value = await store.getAudit(GLOBAL_AUTONOMY_LEVEL_ID);
    } catch {
        entries.value = [];
    } finally {
        loading.value = false;
    }
});
</script>
