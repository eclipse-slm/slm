<template>
  <v-card
    class="slm-offering"
    :class="{'slm-lift': !passive}"
    :ripple="false"
    v-on="passive ? {} : {click: () => $emit('click', serviceOffering)}"
  >
    <offering-image
      :offering="serviceOffering"
      :preview="createOrEditMode"
    />
    <div class="slm-offering__body">
      <div>
        <h2>
          <router-link
            v-if="!passive"
            :to="`/services/offerings/${serviceOffering.id}`"
            @click.stop
          >
            {{ serviceOffering.name }}
          </router-link>
          <template v-else>
            {{ serviceOffering.name }}
          </template>
        </h2>
        <p class="text-muted">
          {{ facts }}
          <span
            v-if="latest"
            class="mono"
          >· {{ latest.version }}</span>
        </p>
      </div>
      <p class="slm-offering__text">
        {{ serviceOffering.shortDescription }}
      </p>
      <div
        v-if="!passive"
        class="d-flex flex-wrap ga-2"
      >
        <v-btn
          color="primary"
          prepend-icon="mdi-rocket-launch-outline"
          :disabled="!latest"
          :to="latest ? `/services/offerings/${serviceOffering.id}/versions/${latest.id}/order` : undefined"
          @click.stop
        >
          {{ $t('catalog.deploy') }}
        </v-btn>
        <v-btn
          prepend-icon="mdi-information-outline"
          :to="`/services/offerings/${serviceOffering.id}`"
          @click.stop
        >
          {{ $t('catalog.details') }}
        </v-btn>
      </div>
    </div>
  </v-card>
</template>

<script setup lang="ts">
/** Tile of an offering in the catalog; `passive` without links, `createOrEditMode` as preview of the form. */
import {computed} from 'vue';
import type {ServiceOfferingDTOApi} from '@/api/service-management/client';
import OfferingImage from '@/components/service_offerings/OfferingImage.vue';
import {versionsByDate} from '@/components/service_offerings/offerings';
import {useServiceOfferingsStore} from '@/stores/serviceOfferingsStore';

const props = defineProps<{
  serviceOffering: ServiceOfferingDTOApi;
  passive?: boolean;
  createOrEditMode?: boolean;
}>();

defineEmits<{click: [offering: ServiceOfferingDTOApi]}>();

const store = useServiceOfferingsStore();
const latest = computed(() => versionsByDate(props.serviceOffering.versions)[0]);
const facts = computed(() => [
  props.serviceOffering.serviceCategoryId != null && store.serviceOfferingCategoryNameById(props.serviceOffering.serviceCategoryId),
  store.serviceVendorById(props.serviceOffering.serviceVendorId)?.name,
].filter(Boolean).join(' · '));
</script>

<style lang="scss">
.slm-offering.v-card {
  display: flex;
  flex-direction: column;
  height: 100%;

  h2 { margin: 0; font-size: 17px; font-weight: 600; line-height: 1.35; overflow-wrap: anywhere; color: rgb(var(--v-theme-heading)); }
  h2 a { color: inherit; text-decoration: none; }
  p { margin: 0; font-size: 14px; }
}

.slm-offering__body { display: flex; flex: 1; flex-direction: column; gap: 12px; padding: 16px 18px 18px; }

.slm-offering__text {
  flex: 1;
  display: -webkit-box;
  overflow: hidden;
  -webkit-box-orient: vertical;
  -webkit-line-clamp: 3;
}
</style>
