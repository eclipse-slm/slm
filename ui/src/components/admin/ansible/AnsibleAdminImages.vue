<template>
  <base-material-card>
    <v-data-table
      id="ansible-admin-images"
      class="slm-stack"
      :headers="headers"
      :items="store.images"
      :items-per-page="25"
      :hide-default-footer="store.images.length <= 25"
      :cell-props="stackedCells"
      :no-data-text="t(`${prefix}.empty`)"
      item-value="image"
    >
      <template #item.image="{ item }">
        <span class="mono image-name">{{ item.image }}</span>
        <v-chip
          v-if="item.isDefault"
          size="small"
          class="ml-2"
        >
          {{ t(`${prefix}.default`) }}
        </v-chip>
        <div
          v-if="item.lastPullError"
          class="text-error image-name"
        >
          {{ t(`${prefix}.pullFailed`) }}: {{ item.lastPullError }}
        </div>
      </template>
      <template #item.present="{ item }">
        <base-status-chip
          v-if="item.pulling"
          tone="info"
          live
          :text="t(`${prefix}.pulling`)"
        />
        <base-status-chip
          v-else
          :tone="item.present ? 'success' : 'neutral'"
          :text="t(`${prefix}.${item.present ? 'present' : 'missing'}`)"
        />
      </template>
      <template #item.usedByJobs="{ item }">
        {{ t(`${prefix}.usedByJobs`, {count: item.usedByJobs ?? 0}) }}
      </template>
      <template #item.lastUsedAt="{ item }">
        {{ formatJobDate(item.lastUsedAt, false) || '–' }}
      </template>
      <template #item.actions="{ item }">
        <v-btn
          size="small"
          prepend-icon="mdi-download"
          :disabled="item.pulling"
          @click="store.pullImage(item.image!)"
        >
          {{ t(`${prefix}.pull`) }}
        </v-btn>
      </template>
    </v-data-table>
  </base-material-card>
</template>

<script setup lang="ts">
import {computed} from "vue";
import {useI18n} from "vue-i18n";
import {useAnsibleAdminStore} from "@/stores/ansibleAdminStore";
import {formatJobDate} from "@/utils/jobStatus";
import {stackedCells} from "@/utils/stackedCells";

const {t} = useI18n();
const store = useAnsibleAdminStore();
const prefix = 'drawer.section.admin.ansible-service.images';

const headers = computed(() => [
    {title: t(`${prefix}.column.image`), key: 'image'},
    {title: t(`${prefix}.column.present`), key: 'present'},
    {title: t(`${prefix}.column.usedByJobs`), key: 'usedByJobs'},
    {title: t(`${prefix}.column.lastUsedAt`), key: 'lastUsedAt'},
    {title: '', key: 'actions', sortable: false, align: 'end' as const},
]);
</script>

<style scoped>
.image-name { overflow-wrap: anywhere; }
</style>
