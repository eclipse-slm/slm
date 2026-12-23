<template>
  <base-page-header
    :title="$t('catalog.title')"
    :text="$t('catalog.text')"
  >
    <v-btn
      v-if="userStore.mayManageOfferings"
      prepend-icon="mdi-pencil-outline"
      to="/services/vendors"
    >
      {{ $t('catalog.manage') }}
    </v-btn>
  </base-page-header>

  <offerings-loader>
    <base-empty-state
      v-if="store.serviceOfferings.length === 0"
      icon="mdi-storefront-outline"
      :title="$t('catalog.empty')"
      :text="$t(userStore.mayManageOfferings ? 'catalog.emptyDeveloper' : 'catalog.emptyText')"
    />
    <template v-else>
      <service-offering-toolbar v-model="filter" />
      <div
        v-if="offerings.length > 0"
        class="slm-tiles"
      >
        <service-offering-card-grid
          v-for="offering in offerings"
          :key="offering.id"
          :service-offering="offering"
          @click="router.push(`/services/offerings/${offering.id}`)"
        />
      </div>
      <base-empty-state
        v-else
        icon="mdi-magnify-close"
        :title="$t('catalog.noMatch')"
        :text="$t('catalog.noMatchText')"
      >
        <v-btn
          prepend-icon="mdi-restore"
          @click="filter = {...NO_FILTER}"
        >
          {{ $t('catalog.showAll') }}
        </v-btn>
      </base-empty-state>
    </template>
  </offerings-loader>
</template>

<script setup lang="ts">
import {computed, ref} from 'vue';
import {useRouter} from 'vue-router';
import OfferingsLoader from '@/components/service_offerings/OfferingsLoader.vue';
import ServiceOfferingCardGrid from '@/components/service_offerings/ServiceOfferingCardGrid.vue';
import ServiceOfferingToolbar from '@/components/service_offerings/ServiceOfferingToolbar.vue';
import {filterOfferings, NO_FILTER, type OfferingFilter} from '@/components/service_offerings/offerings';
import ApiState from '@/api/apiState';
import {useServiceOfferingsStore} from '@/stores/serviceOfferingsStore';
import {useUserStore} from '@/stores/userStore';

const router = useRouter();
const store = useServiceOfferingsStore();
const userStore = useUserStore();
const filter = ref<OfferingFilter>({...NO_FILTER});
const offerings = computed(() => filterOfferings(store.serviceOfferings, filter.value));

// The first load is started by the loader
if (store.apiState !== ApiState.INIT) {
  store.updateStore();
}
</script>
