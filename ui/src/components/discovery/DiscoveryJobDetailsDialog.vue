<script setup lang="ts">
import {computed} from "vue";
import {useI18n} from "vue-i18n";
import CustomDialog from "@/components/base/CustomDialog.vue";
import DiscoveredDevicesTable from "@/components/discovery/DiscoveredDevicesTable.vue";
import {useDiscoveryStore} from "@/stores/discoveryStore";

const props = defineProps<{ show?: boolean; discoveryJobId?: string }>();
const emit = defineEmits<{ (e: 'canceled'): void }>();

const {t} = useI18n();
const discoveryStore = useDiscoveryStore();
const devices = computed(() => discoveryStore.discoveryJobById(props.discoveryJobId)?.discoveryResult ?? []);
</script>

<template>
  <CustomDialog
    :show="show"
    :title="t('discovery.foundTitle', {n: devices.length}, devices.length)"
    width="1000"
    @canceled="emit('canceled')"
  >
    <template #content>
      <discovered-devices-table
        :devices="devices"
        :no-data-text="t('discovery.nothingFound')"
      />
    </template>
  </CustomDialog>
</template>
