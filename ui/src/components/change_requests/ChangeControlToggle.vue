<template>
  <!-- Change control of one resource for admins: shows the effective setting, the menu sets an own one or resets it -->
  <v-menu
    v-if="isAdmin && enabled !== null"
    location="bottom end"
  >
    <template #activator="{ props: menuProps }">
      <v-chip
        v-bind="menuProps"
        size="small"
        :variant="variant"
        :color="enabled ? 'success' : undefined"
        :prepend-icon="enabled ? 'mdi-shield-check' : 'mdi-shield-off-outline'"
        append-icon="mdi-menu-down"
        :title="enabled ? 'Changes need an approved change request' : 'Changes run without a change request'"
        class="change-control-chip"
      >
        Change control {{ enabled ? 'on' : 'off' }}
      </v-chip>
    </template>
    <v-list density="compact">
      <v-list-item
        prepend-icon="mdi-shield-check"
        title="On for this resource"
        :disabled="saving"
        @click="set(true)"
      />
      <v-list-item
        prepend-icon="mdi-shield-off-outline"
        title="Off for this resource"
        :disabled="saving"
        @click="set(false)"
      />
      <v-list-item
        prepend-icon="mdi-backup-restore"
        title="Use global setting"
        :disabled="saving"
        @click="reset()"
      />
    </v-list>
  </v-menu>
</template>

<script setup lang="ts">
import {computed, ref, watch} from "vue";
import {useToast} from "vue-toast-notification";
import logRequestError from "@/api/restApiHelper";
import ServiceManagementClient from "@/api/service-management/service-management-client";
import {useUserStore} from "@/stores/userStore";

const props = withDefaults(defineProps<{ resourceId: string, variant?: 'flat' | 'tonal' | 'outlined' }>(), {
  variant: 'flat',
});

const $toast = useToast();
const userStore = useUserStore();

const enabled = ref<boolean | null>(null);
const saving = ref(false);
const isAdmin = computed(() => (userStore.userRoles as string[]).includes('slm-admin'));

async function load() {
  enabled.value = null;
  if (!isAdmin.value || !props.resourceId) return;
  try {
    enabled.value = !!(await ServiceManagementClient.changeRequestsApi.getResourceSetting(props.resourceId)).data?.enabled;
  } catch (e) {
    // Older service management without change management: show nothing
    logRequestError(e);
  }
}

async function set(value: boolean) {
  saving.value = true;
  try {
    enabled.value = !!(await ServiceManagementClient.changeRequestsApi.putResourceSetting(props.resourceId, {enabled: value}))
      .data?.enabled;
    $toast.success(`Change control ${value ? 'on' : 'off'} for this resource`);
  } catch (e) {
    logRequestError(e);
    $toast.error('Failed to change the change control');
  } finally {
    saving.value = false;
  }
}

async function reset() {
  saving.value = true;
  try {
    await ServiceManagementClient.changeRequestsApi.deleteResourceSetting(props.resourceId);
    await load();
    $toast.success('Resource uses the global setting');
  } catch (e) {
    logRequestError(e);
    $toast.error('Failed to reset the change control');
  } finally {
    saving.value = false;
  }
}

watch(() => props.resourceId, load, {immediate: true});
</script>

<style scoped>
.change-control-chip {
  cursor: pointer;
}
</style>
