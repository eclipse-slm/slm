<template>
  <admin-section name="service-categories">
    <template #actions>
      <v-btn
        color="primary"
        prepend-icon="mdi-plus"
        @click="table?.add()"
      >
        {{ $t('admin.categories.add') }}
      </v-btn>
    </template>
    <service-categories-table ref="table" />
  </admin-section>
</template>

<script setup lang="ts">
import {ref} from 'vue';
import AdminSection from '@/components/admin/AdminSection.vue';
import ServiceCategoriesTable from '@/components/service_offerings/ServiceCategoriesTable.vue';

const table = ref<InstanceType<typeof ServiceCategoriesTable>>();
</script>
