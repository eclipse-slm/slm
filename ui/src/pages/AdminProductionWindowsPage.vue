<template>
  <admin-section
    name="production-windows"
    :text="t('ProductionWindows.Hint')"
    :api-state="store.apiState"
    @retry="store.updateStore()"
  >
    <template #actions>
      <v-btn
        v-if="tab === 'profiles'"
        color="primary"
        prepend-icon="mdi-plus"
        @click="open(null)"
      >
        {{ t('ProductionWindows.Profiles.Add') }}
      </v-btn>
    </template>

    <v-tabs v-model="tab">
      <v-tab value="profiles">
        {{ t('ProductionWindows.Tabs.Profiles') }}
      </v-tab>
      <v-tab value="assignments">
        {{ t('ProductionWindows.Tabs.Assignments') }}
      </v-tab>
    </v-tabs>
    <production-window-profiles-table
      v-if="tab === 'profiles'"
      @edit="open"
    />
    <production-window-assignments v-else />

    <production-window-profile-dialog
      :show="showDialog"
      :profile="selectedProfile"
      @canceled="showDialog = false"
      @confirmed="showDialog = false"
    />
  </admin-section>
</template>

<script setup lang="ts">
import {ref} from 'vue';
import {useI18n} from 'vue-i18n';
import type {ProductionWindowProfile} from '@/api/resource-management/client';
import AdminSection from '@/components/admin/AdminSection.vue';
import ProductionWindowAssignments from '@/components/production_windows/ProductionWindowAssignments.vue';
import ProductionWindowProfileDialog from '@/components/production_windows/ProductionWindowProfileDialog.vue';
import ProductionWindowProfilesTable from '@/components/production_windows/ProductionWindowProfilesTable.vue';
import {useProductionWindowsStore} from '@/stores/productionWindowsStore';

const {t} = useI18n();
const store = useProductionWindowsStore();
const tab = ref('profiles');
const showDialog = ref(false);
const selectedProfile = ref<ProductionWindowProfile | null>(null);

function open(profile: ProductionWindowProfile | null) {
  selectedProfile.value = profile;
  showDialog.value = true;
}

store.updateStore();
</script>
