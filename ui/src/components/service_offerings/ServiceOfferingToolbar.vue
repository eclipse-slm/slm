<template>
  <div
    id="ServiceHeaderFilterRow"
    class="d-flex flex-wrap align-center ga-3"
  >
    <v-text-field
      v-model="filter.text"
      class="slm-catalog-search"
      prepend-inner-icon="mdi-magnify"
      :placeholder="$t('catalog.search')"
      :aria-label="$t('catalog.search')"
      hide-details
      clearable
      @click:clear="filter.text = ''"
    />
    <v-select
      v-if="store.serviceVendors.length > 1"
      v-model="filter.vendorId"
      class="slm-catalog-search"
      :items="store.serviceVendors"
      :label="$t('catalog.vendor')"
      item-title="name"
      item-value="id"
      clearable
      hide-details
    />
    <div class="slm-filter-chips">
      <button
        v-for="chip in chips"
        :key="chip.id ?? 'all'"
        type="button"
        :aria-pressed="chip.active"
        @click="toggle(chip.id)"
      >
        {{ chip.name }}
      </button>
    </div>
  </div>
</template>

<script setup lang="ts">
/** Filter of the catalog: text, any number of categories and the vendor. */
import {computed} from 'vue';
import {useI18n} from 'vue-i18n';
import {useServiceOfferingsStore} from '@/stores/serviceOfferingsStore';
import type {OfferingFilter} from '@/components/service_offerings/offerings';

const filter = defineModel<OfferingFilter>({required: true});
const store = useServiceOfferingsStore();
const {t} = useI18n();

const chips = computed(() => [
  {id: null, name: t('catalog.all'), active: filter.value.categoryIds.length === 0},
  // Only categories with offerings: any other one would show an empty page
  ...store.serviceOfferingCategories
    .filter(category => store.serviceOfferings.some(offering => offering.serviceCategoryId === category.id))
    .map(category => ({id: category.id as number, name: category.name, active: filter.value.categoryIds.includes(category.id as number)})),
]);

function toggle(id: number | null) {
  const ids = filter.value.categoryIds;
  filter.value = {
    ...filter.value,
    categoryIds: id === null ? [] : ids.includes(id) ? ids.filter(other => other !== id) : [...ids, id],
  };
}
</script>

<style lang="scss">
.slm-catalog-search { flex: 1 1 220px; max-width: 340px; }

.slm-filter-chips {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;

  button {
    min-height: 38px;
    padding: 0 14px;
    border: 1px solid rgb(var(--v-theme-line));
    border-radius: 20px;
    background: rgb(var(--v-theme-surface));
    font-weight: 500;

    &:hover { border-color: rgb(var(--v-theme-accent)); }

    &[aria-pressed='true'] {
      border-color: rgb(var(--v-theme-secondary));
      background: rgb(var(--v-theme-active));
      color: rgb(var(--v-theme-secondary));
    }
  }
}

@media (max-width: 760px) {
  .slm-catalog-search { max-width: none; }
}
</style>
