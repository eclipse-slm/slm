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
        :title="t(enabled ? 'changes.control.onHint' : 'changes.control.offHint')"
        class="change-control-chip"
      >
        {{ t(enabled ? 'changes.control.on' : 'changes.control.off') }}
      </v-chip>
    </template>
    <v-list density="compact">
      <v-list-item
        prepend-icon="mdi-shield-check"
        :title="t('changes.control.setOn')"
        :disabled="saving"
        @click="set(true)"
      />
      <v-list-item
        prepend-icon="mdi-shield-off-outline"
        :title="t('changes.control.setOff')"
        :disabled="saving"
        @click="set(false)"
      />
      <v-list-item
        prepend-icon="mdi-backup-restore"
        :title="t('changes.control.useGlobal')"
        :disabled="saving"
        @click="reset()"
      />
    </v-list>
  </v-menu>
</template>

<script setup lang="ts">
import {computed, ref, watch} from "vue";
import {useI18n} from "vue-i18n";
import {useToast} from "@/utils/toast";
import logRequestError from "@/api/restApiHelper";
import ServiceManagementClient from "@/api/service-management/service-management-client";
import {useUserStore} from "@/stores/userStore";

const props = withDefaults(defineProps<{ resourceId: string, variant?: 'flat' | 'tonal' | 'outlined' }>(), {
  variant: 'tonal',
});

const {t} = useI18n();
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
    $toast.success(t(value ? 'changes.control.on' : 'changes.control.off'));
  } catch (e) {
    logRequestError(e);
    $toast.error(t('changes.control.failed'));
  } finally {
    saving.value = false;
  }
}

async function reset() {
  saving.value = true;
  try {
    await ServiceManagementClient.changeRequestsApi.deleteResourceSetting(props.resourceId);
    await load();
    $toast.success(t('changes.control.global'));
  } catch (e) {
    logRequestError(e);
    $toast.error(t('changes.control.failed'));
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
