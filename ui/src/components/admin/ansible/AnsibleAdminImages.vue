<template>
  <v-data-table
    id="ansible-admin-images"
    :headers="headers"
    :items="store.images"
    item-key="image"
  >
    <template #item.image="{ item }">
      {{ item.image }}
      <v-chip
        v-if="item.isDefault"
        size="x-small"
        color="primary"
        class="ml-2"
      >
        {{ t(`${prefix}.default`) }}
      </v-chip>
    </template>
    <template #item.present="{ item }">
      <v-chip
        size="small"
        :color="item.present ? 'success' : 'grey'"
        variant="flat"
      >
        {{ item.present ? t(`${prefix}.present`) : t(`${prefix}.missing`) }}
      </v-chip>
    </template>
    <template #item.usedByJobs="{ item }">
      {{ t(`${prefix}.usedByJobs`, {count: item.usedByJobs ?? 0}) }}
    </template>
    <template #item.lastUsedAt="{ item }">
      {{ formatJobDate(item.lastUsedAt) }}
    </template>
    <template #item.pulling="{ item }">
      <v-chip
        v-if="item.pulling"
        size="small"
        color="info"
        variant="flat"
      >
        <v-progress-circular
          size="14"
          width="2"
          indeterminate
          class="mr-2"
        />
        {{ t(`${prefix}.pulling`) }}
      </v-chip>
      <v-chip
        v-else-if="item.lastPullError"
        size="small"
        color="error"
        variant="flat"
      >
        {{ t(`${prefix}.pullFailed`) }}
        <v-tooltip
          activator="parent"
          location="top"
        >
          {{ item.lastPullError }}
        </v-tooltip>
      </v-chip>
      <v-chip
        v-else-if="item.present"
        size="small"
        color="success"
        variant="tonal"
      >
        {{ t(`${prefix}.present`) }}
      </v-chip>
      <span v-else>-</span>
    </template>
    <template #item.lastPullError="{ item }">
      <span class="text-error">{{ item.lastPullError }}</span>
    </template>
    <template #item.actions="{ item }">
      <v-btn
        size="small"
        color="primary"
        variant="tonal"
        prepend-icon="mdi-download"
        :disabled="item.pulling"
        @click="store.pullImage(item.image!)"
      >
        {{ t(`${prefix}.pull`) }}
      </v-btn>
    </template>
    <template #no-data>
      {{ t(`${prefix}.empty`) }}
    </template>
  </v-data-table>
</template>

<script setup lang="ts">
import {computed} from "vue";
import {useI18n} from "vue-i18n";
import {useAnsibleAdminStore} from "@/stores/ansibleAdminStore";
import {formatJobDate} from "@/utils/jobStatus";

const {t} = useI18n();
const store = useAnsibleAdminStore();
const prefix = 'drawer.section.admin.ansible-service.images';

const headers = computed(() => [
    {title: t(`${prefix}.column.image`), key: 'image'},
    {title: t(`${prefix}.column.present`), key: 'present'},
    {title: t(`${prefix}.column.usedByJobs`), key: 'usedByJobs'},
    {title: t(`${prefix}.column.lastUsedAt`), key: 'lastUsedAt'},
    {title: t(`${prefix}.column.pulling`), key: 'pulling'},
    {title: t(`${prefix}.column.lastPullError`), key: 'lastPullError', sortable: false},
    {title: t(`${prefix}.column.actions`), key: 'actions', sortable: false},
]);
</script>
