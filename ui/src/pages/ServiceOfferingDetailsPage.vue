<template>
  <offerings-loader>
    <base-empty-state
      v-if="!offering"
      icon="mdi-package-variant-remove"
      :title="$t('catalog.notFound')"
    >
      <v-btn to="/services/offerings">
        {{ $t('catalog.title') }}
      </v-btn>
    </base-empty-state>
    <template v-else>
      <base-page-header
        :title="offering.name ?? ''"
        :text="offering.shortDescription"
        :back="{title: $t('catalog.title'), to: '/services/offerings'}"
      >
        <v-select
          v-if="versions.length > 1"
          v-model="versionId"
          class="slm-version-select"
          density="compact"
          :items="versions"
          item-title="version"
          item-value="id"
          :label="$t('catalog.version')"
          hide-details
        />
        <v-btn
          prepend-icon="mdi-update"
          @click="rolloutDialog = true"
        >
          {{ $t('ServiceRollouts.rollOutVersion') }}
        </v-btn>
        <v-btn
          color="primary"
          prepend-icon="mdi-rocket-launch-outline"
          :disabled="!versionId"
          :to="versionId ? `/services/offerings/${offering.id}/versions/${versionId}/order` : undefined"
        >
          {{ $t('catalog.deploy') }}
        </v-btn>
      </base-page-header>

      <v-tabs
        v-model="tab"
        show-arrows
      >
        <v-tab
          v-for="name in TABS"
          :key="name"
          :value="name"
        >
          {{ $t(`catalog.tabs.${name}`) }}
        </v-tab>
      </v-tabs>

      <div
        v-show="tab === 'overview'"
        class="slm-two"
      >
        <service-offering-details-overview
          :service-offering="offering"
          :version="version"
        />
        <offering-instances
          :service-offering="offering"
        />
      </div>
      <service-offering-details-requirements
        v-if="tab === 'requirements'"
        :service-offering="offering"
        :service-offering-version-id="versionId"
      />
      <service-offering-details-dependencies
        v-if="tab === 'dependencies'"
        :service-offering="offering"
        :service-offering-version-id="versionId"
      />
      <service-offering-details-bill-of-materials
        v-if="tab === 'billOfMaterials'"
        :service-offering="offering"
        :service-offering-version-id="versionId"
      />

      <service-rollout-dialog
        :show="rolloutDialog"
        :service-offering-id="serviceOfferingId"
        :initial-version-id="versionId"
        @closed="rolloutDialog = false"
      />
    </template>
  </offerings-loader>
</template>

<script setup lang="ts">
import '@/design/catalog.scss';
import {computed, ref, watch} from 'vue';
import OfferingInstances from '@/components/service_offerings/OfferingInstances.vue';
import OfferingsLoader from '@/components/service_offerings/OfferingsLoader.vue';
import ServiceOfferingDetailsOverview from '@/components/service_offerings/ServiceOfferingDetailsOverview.vue';
import ServiceOfferingDetailsRequirements from '@/components/service_offerings/ServiceOfferingDetailsRequirements.vue';
import ServiceOfferingDetailsBillOfMaterials from '@/components/service_offerings/bill_of_materials/ServiceOfferingDetailsBillOfMaterials.vue';
import ServiceOfferingDetailsDependencies from '@/components/service_offerings/bill_of_materials/ServiceOfferingDetailsDependencies.vue';
import {versionsByDate} from '@/components/service_offerings/offerings';
import ServiceRolloutDialog from '@/components/service_rollouts/ServiceRolloutDialog.vue';
import {useServiceOfferingsStore} from '@/stores/serviceOfferingsStore';

const props = defineProps<{serviceOfferingId: string}>();

const TABS = ['overview', 'requirements', 'dependencies', 'billOfMaterials'];

const store = useServiceOfferingsStore();
const tab = ref('overview');
const rolloutDialog = ref(false);
const versionId = ref<string>();
const offering = computed(() => store.serviceOfferingById(props.serviceOfferingId));
const versions = computed(() => versionsByDate(offering.value?.versions));
const version = computed(() => versions.value.find(v => v.id === versionId.value));

// The newest version, unless the chosen one still exists after a refresh
watch(versions, list => {
  if (!list.some(v => v.id === versionId.value)) {
    versionId.value = list[0]?.id;
  }
}, {immediate: true});
</script>

<style lang="scss">
.slm-version-select { flex: 0 1 170px; min-width: 150px; }
</style>
