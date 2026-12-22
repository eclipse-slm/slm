<template>
  <v-container
    id="admin-production-windows"
    fluid
    tag="section"
  >
    <div
      v-if="apiStateLoading"
      class="text-center"
    >
      <v-progress-circular
        :size="70"
        :width="7"
        color="primary"
        indeterminate
      />
    </div>
    <div v-if="apiStateError">
      Error
    </div>

    <base-material-card v-if="apiStateLoaded">
      <template #heading>
        <overview-heading :text="t(`${prefix}.Title`)" />
      </template>

      <v-card-text class="text-body-medium text-medium-emphasis">
        {{ t(`${prefix}.Hint`) }}
      </v-card-text>

      <v-tabs
        v-model="tab"
        color="primary"
      >
        <v-tab value="profiles">
          {{ t(`${prefix}.Tabs.Profiles`) }}
        </v-tab>
        <v-tab value="assignments">
          {{ t(`${prefix}.Tabs.Assignments`) }}
        </v-tab>
      </v-tabs>

      <v-window
        v-model="tab"
        class="mt-4"
      >
        <v-window-item value="profiles">
          <ProductionWindowProfilesTable @edit="onEdit" />
          <v-btn
            color="secondary"
            class="ma-4"
            prepend-icon="mdi-plus"
            @click="onCreate"
          >
            {{ t(`${prefix}.Profiles.Add`) }}
          </v-btn>
        </v-window-item>
        <v-window-item value="assignments">
          <ProductionWindowAssignments />
        </v-window-item>
      </v-window>
    </base-material-card>

    <ProductionWindowProfileDialog
      :show="showDialog"
      :profile="selectedProfile"
      @canceled="showDialog = false"
      @confirmed="showDialog = false"
    />
  </v-container>
</template>

<script setup lang="ts">
import { computed, onMounted, ref } from 'vue';
import { useI18n } from 'vue-i18n';
import ApiState from '@/api/apiState';
import type { ProductionWindowProfile } from '@/api/resource-management/client';
import OverviewHeading from '@/components/base/OverviewHeading.vue';
import ProductionWindowAssignments from '@/components/production_windows/ProductionWindowAssignments.vue';
import ProductionWindowProfileDialog from '@/components/production_windows/ProductionWindowProfileDialog.vue';
import ProductionWindowProfilesTable from '@/components/production_windows/ProductionWindowProfilesTable.vue';
import { useProductionWindowsStore } from '@/stores/productionWindowsStore';

const { t } = useI18n();
const store = useProductionWindowsStore();
const prefix = 'ProductionWindows';

const tab = ref('profiles');
const showDialog = ref(false);
const selectedProfile = ref<ProductionWindowProfile | null>(null);

const apiStateLoaded = computed(() => store.apiState === ApiState.LOADED || store.apiState === ApiState.UPDATING);
const apiStateLoading = computed(() => store.apiState === ApiState.LOADING || store.apiState === ApiState.INIT);
const apiStateError = computed(() => store.apiState === ApiState.ERROR);

function onCreate() {
  selectedProfile.value = null;
  showDialog.value = true;
}

function onEdit(profile: ProductionWindowProfile) {
  selectedProfile.value = profile;
  showDialog.value = true;
}

onMounted(() => {
  store.updateStore();
});
</script>
