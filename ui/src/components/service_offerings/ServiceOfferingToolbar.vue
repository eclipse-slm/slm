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
    <v-autocomplete
      v-model="filter.categoryIds"
      class="slm-catalog-search"
      :items="categories"
      :label="$t('catalog.categories')"
      item-title="name"
      item-value="id"
      multiple
      clearable
      clear-on-select
      hide-details
    >
      <template #selection="{item, index}">
        <span
          v-if="index === 0"
          class="text-truncate"
        >{{ item.title ?? item.name }}</span>
        <span
          v-else-if="index === 1"
          class="text-muted ml-1"
        >+{{ filter.categoryIds.length - 1 }}</span>
      </template>
    </v-autocomplete>
  </div>
</template>

<script setup lang="ts">
/** Filter of the catalog: text, any number of categories and the vendor. */
import {computed} from 'vue';
import {useServiceOfferingsStore} from '@/stores/serviceOfferingsStore';
import type {OfferingFilter} from '@/components/service_offerings/offerings';

const filter = defineModel<OfferingFilter>({required: true});
const store = useServiceOfferingsStore();

// Only categories with offerings: any other one would show an empty page
const categories = computed(() => store.serviceOfferingCategories
  .filter(category => store.serviceOfferings.some(offering => offering.serviceCategoryId === category.id)));
</script>

<style lang="scss">
.slm-catalog-search { flex: 1 1 220px; max-width: 340px; }

@media (max-width: 760px) {
  .slm-catalog-search { max-width: none; }
}
</style>
