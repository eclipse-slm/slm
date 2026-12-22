<script setup lang="ts">
import { computed, ref, watch } from 'vue';
import PlatformManagementClient, { type UserOverviewResponse } from '@/api/platform-management/platform-management-client';
import CustomDialog from '@/components/base/CustomDialog.vue';
import UserRolesSelect from '@/components/admin/UserRolesSelect.vue';
import { useUserStore } from '@/stores/userStore';
import { useToast } from '@/utils/toast';

const props = defineProps<{
  /** The user whose roles are edited; the dialog is open while it is set */
  user: UserOverviewResponse | null;
  assignableRoles: string[];
}>();
const emit = defineEmits<{ closed: []; saved: [] }>();

const $toast = useToast();
const userStore = useUserStore();

const selected = ref<string[]>([]);
const saving = ref(false);
const error = ref('');

watch(() => props.user, (user) => {
  selected.value = [...(user?.roles ?? [])];
  error.value = '';
}, { immediate: true });

const isOwnUser = computed(() =>
  props.user !== null && props.user.username.toLowerCase() === userStore.userName?.toLowerCase());
const revoked = computed(() => (props.user?.roles ?? []).filter(role => !selected.value.includes(role)));
const changed = computed(() =>
  revoked.value.length > 0 || selected.value.length !== (props.user?.roles.length ?? 0));

async function onSave() {
  if (!props.user) {
    return;
  }
  saving.value = true;
  error.value = '';
  try {
    await PlatformManagementClient.setUserRoles(props.user.username, selected.value);
    $toast.info(`Roles of '${props.user.username}' saved`);
    emit('saved');
  } catch (e) {
    const data = (e as { response?: { data?: { message?: string } } })?.response?.data;
    error.value = data?.message ?? 'Failed to save the roles';
  } finally {
    saving.value = false;
  }
}
</script>

<template>
  <CustomDialog
    :show="user !== null"
    :title="`Roles of ${user?.username ?? ''}`"
    width="600"
    @canceled="emit('closed')"
  >
    <template #content>
      <UserRolesSelect
        v-model="selected"
        :roles="assignableRoles"
        :admin-locked="isOwnUser && (user?.roles.includes('slm-admin') ?? false)"
      />
      <v-alert
        v-if="revoked.length > 0"
        type="warning"
        variant="tonal"
        density="compact"
        class="mt-4"
      >
        Revoking roles logs the user out. Access tokens that were already issued keep the roles until they expire.
      </v-alert>
      <v-alert
        v-if="error !== ''"
        type="error"
        variant="tonal"
        density="compact"
        class="mt-4"
      >
        {{ error }}
      </v-alert>
    </template>
    <template #actions>
      <v-spacer />
      <v-btn @click="emit('closed')">
        Cancel
      </v-btn>
      <v-btn
        color="primary"
        :disabled="!changed"
        :loading="saving"
        data-testid="save-roles-button"
        @click="onSave"
      >
        Save
      </v-btn>
    </template>
  </CustomDialog>
</template>
