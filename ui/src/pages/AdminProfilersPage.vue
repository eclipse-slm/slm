<template>
  <admin-section
    name="profilers"
    :api-state="store.apiState"
    @retry="store.updateStore()"
  >
    <template #actions>
      <v-btn
        color="primary"
        prepend-icon="mdi-plus"
        @click="open(null)"
      >
        {{ $t('admin.profilers.add') }}
      </v-btn>
    </template>
    <profilers-table @edit="open" />
    <profiler-dialog
      :show="showDialog"
      :profiler="selectedProfiler"
      @canceled="showDialog = false"
      @confirmed="showDialog = false"
    />
  </admin-section>
</template>

<script setup lang="ts">
import {ref} from 'vue';
import type {Profiler} from '@/api/resource-management/client';
import AdminSection from '@/components/admin/AdminSection.vue';
import ProfilerDialog from '@/components/profilers/ProfilerDialog.vue';
import ProfilersTable from '@/components/profilers/ProfilersTable.vue';
import {useProfilersStore} from '@/stores/profilersStore';

const store = useProfilersStore();
const showDialog = ref(false);
const selectedProfiler = ref<Profiler | null>(null);

function open(profiler: Profiler | null) {
  selectedProfiler.value = profiler;
  showDialog.value = true;
}

store.updateStore();
</script>
