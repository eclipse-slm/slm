<template>
  <admin-section
    name="capabilities"
    :api-state="store.apiState"
    @retry="store.updateStore()"
  >
    <template #actions>
      <v-btn
        color="primary"
        prepend-icon="mdi-plus"
        @click="showCreateDialog = true"
      >
        {{ $t('admin.capabilities.add') }}
      </v-btn>
    </template>
    <capabilities-table />
    <capability-create-dialog
      :show="showCreateDialog"
      @canceled="showCreateDialog = false"
      @confirmed="showCreateDialog = false"
    />
  </admin-section>
</template>

<script setup lang="ts">
import {ref} from 'vue';
import AdminSection from '@/components/admin/AdminSection.vue';
import CapabilitiesTable from '@/components/capabilities/CapabilitiesTable.vue';
import CapabilityCreateDialog from '@/components/capabilities/CapabilityCreateDialog.vue';
import {useCapabilitiesStore} from '@/stores/capabilitiesStore';

const store = useCapabilitiesStore();
const showCreateDialog = ref(false);

store.updateStore();
</script>
