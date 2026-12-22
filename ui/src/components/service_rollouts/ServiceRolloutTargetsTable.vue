<script setup lang="ts">
import {computed, ref} from "vue";
import {useI18n} from "vue-i18n";
import type {ServiceRolloutTarget} from "@/api/service-management/client";
import RolloutStateChip from "@/components/service_rollouts/RolloutStateChip.vue";
import TargetLabel from "@/components/services/TargetLabel.vue";
import {useTargetNames} from "@/components/services/useTargetNames";

/** Targets of a rollout (preview or running): device, instance, version change, state and message. */
const props = defineProps<{ targets: ServiceRolloutTarget[] }>();

const {t} = useI18n();
const {targetName} = useTargetNames();
const search = ref('');
const state = ref<string | null>(null);

const states = computed(() => {
  const counts = new Map<string, number>();
  props.targets.forEach(target => counts.set(target.state!, (counts.get(target.state!) ?? 0) + 1));
  return [...counts].map(([value, n]) => ({value, title: `${t(`rollouts.state.${value}`)} (${n})`}));
});

const rows = computed(() => {
  const text = (search.value ?? '').trim().toLowerCase();
  return props.targets
    .map(target => ({...target, device: targetName(target.resourceId)}))
    .filter(target => (!state.value || target.state === state.value)
      && (!text || [target.device, target.serviceInstanceId, target.message].some(value => value?.toLowerCase().includes(text))));
});

const headers = computed(() => [
  column('device', 'resource'),
  column('serviceInstanceId', 'instance'),
  column('version', 'version', false),
  column('state', 'state'),
  column('message', 'message', false),
]);

function column(key: string, text: string, sortable = true) {
  const title = t(`ServiceRollouts.headers.${text}`);
  return {title, key, sortable, cellProps: {'data-label': title}};
}
</script>

<template>
  <div>
    <div
      v-if="props.targets.length > 10"
      class="d-flex flex-wrap ga-3 mb-2"
    >
      <v-text-field
        v-model="search"
        :label="t('rollouts.searchTargets')"
        prepend-inner-icon="mdi-magnify"
        density="compact"
        clearable
        hide-details
        max-width="360"
      />
      <v-select
        v-model="state"
        :items="states"
        :label="t('ServiceRollouts.headers.state')"
        density="compact"
        clearable
        hide-details
        max-width="260"
      />
    </div>
    <v-data-table
      class="slm-stack"
      :headers="headers"
      :items="rows"
      item-value="id"
      :items-per-page="25"
      :hide-default-footer="rows.length <= 25"
      :no-data-text="t('rollouts.noTargets')"
    >
      <template #item.device="{ item }">
        <TargetLabel :resource-id="item.resourceId" />
      </template>
      <template #item.serviceInstanceId="{ item }">
        <router-link
          v-if="item.serviceInstanceId"
          class="mono"
          :title="item.serviceInstanceId"
          :to="`/services/instances?service=${item.serviceInstanceId}`"
        >
          {{ item.serviceInstanceId.substring(0, 8) }}
        </router-link>
      </template>
      <template #item.version="{ item }">
        <span class="text-no-wrap">
          {{ item.fromVersion ?? '?' }}
          <v-icon
            icon="mdi-arrow-right"
            size="small"
          />
          {{ item.toVersion ?? '?' }}
        </span>
      </template>
      <template #item.state="{ item }">
        <RolloutStateChip :state="item.state" />
      </template>
      <template #item.message="{ item }">
        {{ item.message }}
        <router-link
          v-if="item.ansibleJobId"
          :to="`/jobs/${item.ansibleJobId}`"
        >
          {{ t('ServiceRollouts.job') }}
        </router-link>
      </template>
    </v-data-table>
  </div>
</template>
