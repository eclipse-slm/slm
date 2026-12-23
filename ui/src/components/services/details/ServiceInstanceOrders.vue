<template>
  <v-data-table
    class="slm-stack"
    :headers="orderHeaders"
    :items="orders"
    item-value="id"
    :hide-default-footer="orders.length <= 10"
    :no-data-text="t('services.noEntries')"
  >
    <template #item.created="{ item }">
      {{ formatDateTime(item.created) }}
    </template>
    <template #item.id="{ item }">
      <span class="mono">{{ item.id }}</span>
    </template>
    <template #item.serviceOrderResult="{ item }">
      <OrderResult :result="item.serviceOrderResult" />
    </template>
  </v-data-table>
</template>

<script setup lang="ts">
import {computed} from "vue";
import {useI18n} from "vue-i18n";
import type {ServiceInstanceDetails} from "@/api/service-management/client";
import OrderResult from "@/components/services/details/OrderResult.vue";
import {formatDateTime} from "@/utils/dateUtils";

defineProps<{ orders: NonNullable<ServiceInstanceDetails['orderHistory']> }>();

const {t} = useI18n();
const orderHeaders = computed(() => [
  column('created', 'time'), column('id', 'order'), column('serviceOrderResult', 'result'),
]);

function column(key: string, text: string) {
  const title = t(`services.history.${text}`);
  return {title, key, sortable: false, cellProps: {'data-label': title}};
}
</script>
