<template>
  <confirm-dialog
    :show="show"
    :title="t('discovery.scan')"
    :confirm-button-label="t('discovery.startScan')"
    :cancel-button-label="t('discovery.cancel')"
    :confirm-button-disabled="!driver"
    width="560"
    @canceled="emit('canceled')"
    @confirmed="emit('completed', driver!, {filterValues, optionValues})"
  >
    <template #content>
      <p
        v-if="drivers.length === 0"
        class="text-muted"
      >
        {{ t('discovery.noDrivers') }}
      </p>
      <v-select
        v-else
        v-model="driver"
        :items="driverItems"
        :label="t('discovery.driver')"
        autofocus
      />

      <template v-if="driver">
        <template v-if="driver.discoveryRequestFilters?.length">
          <h3 class="scan-heading">
            {{ t('discovery.filters') }}
          </h3>
          <v-text-field
            v-for="filter in driver.discoveryRequestFilters"
            :key="filter.key"
            v-model="filterValues[filter.key!]"
            :label="filter.key"
            clearable
          />
        </template>
        <template v-if="driver.discoveryRequestOptions?.length">
          <h3 class="scan-heading">
            {{ t('discovery.options') }}
          </h3>
          <v-text-field
            v-for="option in driver.discoveryRequestOptions"
            :key="option.key"
            v-model="optionValues[option.key!]"
            :label="option.key"
            clearable
          />
        </template>
      </template>
    </template>
  </confirm-dialog>
</template>

<script setup lang="ts">
import {computed, ref, watch} from "vue";
import {useI18n} from "vue-i18n";
import type {DiscoveryRequest, DriverInfo} from "@/api/resource-management/client";
import ConfirmDialog from "@/components/base/ConfirmDialog.vue";

const props = withDefaults(defineProps<{ show?: boolean; drivers?: DriverInfo[] }>(), {show: false, drivers: () => []});
const emit = defineEmits<{
  (e: 'canceled'): void;
  (e: 'completed', driver: DriverInfo, request: DiscoveryRequest): void;
}>();

const {t} = useI18n();
const driver = ref<DriverInfo>();
const filterValues = ref<Record<string, string>>({});
const optionValues = ref<Record<string, string>>({});

const driverItems = computed(() => props.drivers
  .map(value => ({
    value,
    title: value.name || value.instanceId || '',
    props: {subtitle: [value.vendorName, value.version].filter(Boolean).join(' · ')},
  }))
  .sort((a, b) => a.title.localeCompare(b.title, undefined, {sensitivity: 'base'})
    || (a.value.instanceId ?? '').localeCompare(b.value.instanceId ?? '')));

watch(() => props.show, show => {
  if (show) {
    // The only driver needs no choice
    driver.value = props.drivers.length === 1 ? props.drivers[0] : undefined;
  }
});
// Filters and options belong to the driver
watch(driver, () => {
  filterValues.value = {};
  optionValues.value = {};
});
</script>

<style scoped>
.scan-heading {
  margin: 8px 0 12px;
  font-size: 14px;
  font-weight: 600;
  color: rgb(var(--v-theme-heading));
}
</style>
