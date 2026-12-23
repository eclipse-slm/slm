<template>
  <admin-section name="service-vendors">
    <template #actions>
      <v-btn
        color="primary"
        prepend-icon="mdi-plus"
        @click="table?.add()"
      >
        {{ $t('admin.vendors.add') }}
      </v-btn>
    </template>
    <service-vendor-table
      ref="table"
      @service-vendor-clicked="vendor = $event"
    />
  </admin-section>

  <service-vendor-developers-table
    :service-vendor="vendor"
    @closed="vendor = null"
  />
</template>

<script setup lang="ts">
import {ref} from 'vue';
import type {ServiceVendor} from '@/api/service-management/client';
import AdminSection from '@/components/admin/AdminSection.vue';
import ServiceVendorDevelopersTable from '@/components/service_vendors/ServiceVendorDevelopersTable.vue';
import ServiceVendorTable from '@/components/service_vendors/ServiceVendorTable.vue';

const table = ref<InstanceType<typeof ServiceVendorTable>>();
const vendor = ref<ServiceVendor | null>(null);
</script>
