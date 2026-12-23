<template>
  <div>
    <progress-circular v-if="apiState===ApiState.LOADING" />

    <div v-else>
      <div class="d-flex align-center flex-wrap ga-3 mb-4">
        <v-select
          v-model="selectedInterval"
          :items="intervals"
          :label="$t('devices.hardware.interval')"
          :hint="$t('devices.hardware.next', {seconds: remainingTime})"
          persistent-hint
          density="compact"
          max-width="220"
          item-title="text"
          item-value="value"
        />
        <v-spacer />
        <v-btn
          prepend-icon="mdi-refresh"
          @click="getMetric"
        >
          {{ $t('devices.hardware.refresh') }}
        </v-btn>
      </div>
      <v-data-table
        v-if="metrics.length > 0"
        :headers="headers"
        :items-per-page="50"
        item-key="name"
        :items="metrics"
        hide-default-footer
      >
        <template #item.value="{ item }">
          {{ formatMetric(item) }}
        </template>
      </v-data-table>
      <div
        v-else
        class="my-4"
      >
        <v-alert
          type="info"
        >
          {{ $t('devices.hardware.none') }}
        </v-alert>
      </div>
    </div>
  </div>
</template>

<script setup>
import { computed, ref, onMounted, onBeforeUnmount, watch } from 'vue';
import { useI18n } from 'vue-i18n';
import ResourceManagementClient from "@/api/resource-management/resource-management-client";
import ApiState from "@/api/apiState";
import ProgressCircular from "@/components/base/ProgressCircular.vue";

const props = defineProps({
  resourceId: {
    type: String,
    default: ""
  }
});

const {t} = useI18n();
const headers = computed(() => [
  { title: t('devices.hardware.category'), value: 'category' },
  { title: t('devices.hardware.metric'), value: 'name' },
  { title: t('devices.hardware.value'), value: 'value' },
]);

const UNITS = { '%': [1, '%'], bytes: [1e9, 'GB'], kilobytes: [1e6, 'GB'] };
function formatMetric({value, unit}) {
  if (value === undefined || value === null || value === '') {
    return '–';
  }
  const [divisor, symbol] = UNITS[unit] ?? [];
  return symbol && !Number.isNaN(parseFloat(value)) ? `${(parseFloat(value) / divisor).toFixed(2)} ${symbol}` : value;
}

const metrics = ref([]);
const pollMetrics = ref(true);
const apiState = ref(ApiState.LOADING);
const intervals = ref([
  { text: '1 s', value: 1 },
  { text: '5 s', value: 5 },
  { text: '10 s', value: 10 },
  { text: '30 s', value: 30 },
  { text: '60 s', value: 60 }
]);
const selectedInterval = ref(5);
const remainingTime = ref(selectedInterval.value);

const getMetric = () => {
  ResourceManagementClient.metricsApi.getMetric(props.resourceId).then(response => {
    apiState.value = ApiState.LOADED;

    const metric = response.data;

    if (Object.keys(metric).length === 0) {
      return;
    }

    if (pollMetrics.value) {
      setTimeout(getMetric, selectedInterval.value * 1000);
    }
    metrics.value = [];
    metrics.value.push({ category: t('devices.hardware.system'), name: 'OS', value: metric.OS });
    metrics.value.push({ category: 'CPU', name: t('devices.hardware.architecture'), value: metric.ProArc });
    metrics.value.push({ category: 'CPU', name: t('devices.hardware.usage'), value: metric.CPULoad, unit: '%' });
    metrics.value.push({ category: 'RAM', name: t('devices.hardware.installed'), value: metric.SizOfTheRam, unit: 'kilobytes' });
    metrics.value.push({ category: 'RAM', name: t('devices.hardware.usage'), value: metric.AllocatedMemory, unit: '%' });

    remainingTime.value = selectedInterval.value;
  }).catch((e) => {
    console.log(e);
    apiState.value = ApiState.LOADED;
    metrics.value = [];
  });
};

const updateRemainingTime = () => {
  if (remainingTime.value > 0) {
    remainingTime.value--;
  }
};

let countdown;

onMounted(() => {
  getMetric();
  countdown = setInterval(updateRemainingTime, 1000);
});

onBeforeUnmount(() => {
  pollMetrics.value = false;
  clearInterval(countdown);
});

watch(selectedInterval, (newInterval) => {
  remainingTime.value = newInterval;
});
</script>
