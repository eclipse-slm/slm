<template>
  <base-material-card>
    <offering-image
      :offering="serviceOffering"
      class="mx-n4 mt-n3 mb-4"
    />
    <p class="slm-pre-line">
      {{ serviceOffering.description }}
    </p>
    <dl class="slm-facts">
      <template
        v-for="[key, value, mono] in facts"
        :key="key"
      >
        <dt>{{ $t(`catalog.${key}`) }}</dt>
        <dd :class="{mono}">
          {{ value }}
        </dd>
      </template>
    </dl>
  </base-material-card>
</template>

<script setup lang="ts">
import {computed} from 'vue';
import {useI18n} from 'vue-i18n';
import type {ServiceOfferingDTOApi} from '@/api/service-management/client';
import OfferingImage from '@/components/service_offerings/OfferingImage.vue';
import {useServiceOfferingsStore} from '@/stores/serviceOfferingsStore';
import {formatJobDate} from '@/utils/jobStatus';

const props = defineProps<{
  serviceOffering: ServiceOfferingDTOApi;
  version?: {version?: string, created?: string};
}>();

const store = useServiceOfferingsStore();
const {t} = useI18n();

const facts = computed(() => ([
  ['version', props.version?.version ?? t('catalog.noVersion'), true],
  ['created', props.version?.created && formatJobDate(props.version.created, false)],
  ['category', store.serviceOfferingCategoryNameById(props.serviceOffering.serviceCategoryId)],
  ['vendor', store.serviceVendorById(props.serviceOffering.serviceVendorId)?.name],
  ['source', t(props.serviceOffering.scmBased ? 'catalog.sourceGit' : 'catalog.sourceManual')],
  ['id', props.serviceOffering.id, true],
] as [string, string | undefined, boolean?][]).filter(([, value]) => value));
</script>

<style lang="scss">
.slm-pre-line { white-space: pre-line; overflow-wrap: anywhere; }
</style>
