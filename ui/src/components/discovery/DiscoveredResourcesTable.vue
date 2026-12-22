<template>
  <div class="inbox-filters">
    <v-text-field
      v-model="search"
      class="inbox-filters__search"
      :label="t('discovery.search')"
      prepend-inner-icon="mdi-magnify"
      density="compact"
      clearable
      hide-details
    />
    <v-switch
      v-for="filter in FILTERS"
      :key="filter"
      :model-value="inboxFilter[filter]"
      :label="t(`discovery.filter.${filter}`)"
      :title="t(`discovery.filterHint.${filter}`)"
      color="secondary"
      density="compact"
      hide-details
      @update:model-value="value => discoveryStore.setInboxFilter({[filter]: !!value})"
    />
  </div>
  <discovered-devices-table
    id="table-discovered-resources"
    v-model="selected"
    :devices="discoveredResources"
    :search="search ?? ''"
    :items-per-page="25"
    show-select
    :row-props="({item}) => ({class: {'inbox-row': true, 'bg-active': selected.includes(item.resultId)}})"
    :loading="apiState === ApiState.LOADING || apiState === ApiState.UPDATING"
    :no-data-text="t('discovery.allHidden')"
    @click:row="(_event: unknown, row: any) => row.toggleSelect({value: row.item.resultId, selectable: true})"
  />
</template>

<script setup lang="ts">
import {ref} from "vue";
import {storeToRefs} from "pinia";
import {useI18n} from "vue-i18n";
import ApiState from "@/api/apiState";
import DiscoveredDevicesTable from "@/components/discovery/DiscoveredDevicesTable.vue";
import {useDiscoveryStore} from "@/stores/discoveryStore";

const FILTERS = ['includeIgnored', 'onlyLatestJobs', 'removeDuplicates'] as const;

/** Ids of the selected results. */
const selected = defineModel<string[]>({required: true});

const {t} = useI18n();
const discoveryStore = useDiscoveryStore();
const {discoveredResources, apiState, inboxFilter} = storeToRefs(discoveryStore);
const search = ref<string | null>('');
</script>

<style lang="scss">
.inbox-filters {
  display: flex;
  flex-wrap: wrap;
  gap: 4px 24px;
  align-items: center;
  padding: 16px;

  &__search { flex: 1 1 240px; max-width: 420px; }
  .v-switch { flex: 0 0 auto; }
}

.inbox-row { cursor: pointer; }
</style>
