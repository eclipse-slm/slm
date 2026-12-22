<template>
  <base-page-header
    :title="t('provider.title')"
    :text="t('provider.text')"
  />

  <base-empty-state
    v-if="hosts.length === 0 && store.apiState !== ApiState.LOADING"
    icon="mdi-server-off"
    :title="t('provider.empty')"
    :text="t('provider.emptyText')"
  />
  <v-card v-else>
    <div class="pa-4">
      <v-text-field
        v-model="search"
        :label="t('provider.search')"
        prepend-inner-icon="mdi-magnify"
        density="compact"
        max-width="420"
        clearable
        hide-details
      />
    </div>
    <v-data-table
      id="service-hoster-table"
      class="slm-stack"
      :headers="headers"
      :items="hosts"
      :items-per-page="25"
      :cell-props="stackedCells"
      :search="search ?? ''"
      :loading="store.apiState === ApiState.LOADING"
    >
      <template #item.target="{ item }">
        <TargetLabel :resource-id="item.resourceId" />
      </template>
      <template #item.status="{ item }">
        <base-status-chip
          :tone="TONES[item.status] ?? 'neutral'"
          :text="t(`provider.status.${item.status}`)"
        />
      </template>
    </v-data-table>
  </v-card>
</template>

<script setup lang="ts">
import {computed, onMounted, ref} from "vue";
import {useI18n} from "vue-i18n";
import ApiState from "@/api/apiState";
import TargetLabel from "@/components/services/TargetLabel.vue";
import {useTargetNames} from "@/components/services/useTargetNames";
import {useProviderStore} from "@/stores/providerStore";
import {stackedCells} from "@/utils/stackedCells";

const TONES: Record<string, 'success' | 'error' | 'info'> = {READY: 'success', FAILED: 'error', INSTALL: 'info', UNINSTALL: 'info'};

/** The part of the capability service that devices and clusters have in common. */
interface HostService {
  resourceId?: string;
  status?: string;
  capability?: { name?: string };
}

const {t} = useI18n();
const store = useProviderStore();
const {targetName} = useTargetNames();
const search = ref<string | null>('');

const hosts = computed(() => store.serviceHosters.map(host => {
  const service = (host.capabilityService ?? {}) as HostService;
  return {
    resourceId: service.resourceId,
    target: targetName(service.resourceId),
    capability: service.capability?.name ?? host.capabilityClass ?? '–',
    status: service.status ?? 'UNKNOWN',
  };
}));

const headers = computed(() => ['target', 'capability', 'status'].map(key => ({title: t(`provider.column.${key}`), key})));

onMounted(() => store.updateStore());
</script>
