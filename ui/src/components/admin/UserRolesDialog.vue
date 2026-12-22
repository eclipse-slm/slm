<script setup lang="ts">
import { computed, ref, watch } from 'vue';
import { useI18n } from 'vue-i18n';
import PlatformManagementClient, { type UserOverviewResponse } from '@/api/platform-management/platform-management-client';
import CustomDialog from '@/components/base/CustomDialog.vue';
import UserRolesSelect from '@/components/admin/UserRolesSelect.vue';
import { useUserStore } from '@/stores/userStore';
import { apiErrorMessage } from '@/utils/apiError';
import { useToast } from '@/utils/toast';

const props = defineProps<{
  /** The user whose roles are edited; the dialog is open while it is set */
  user: UserOverviewResponse | null;
  assignableRoles: string[];
}>();
const emit = defineEmits<{ closed: []; saved: [] }>();

const { t } = useI18n();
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
    $toast.info(t('admin.users.rolesSaved', { name: props.user.username }));
    emit('saved');
  } catch (e) {
    error.value = apiErrorMessage(e, t('admin.users.rolesFailed'));
  } finally {
    saving.value = false;
  }
}
</script>

<template>
  <CustomDialog
    :show="user !== null"
    :title="$t('admin.users.rolesOf', { name: user?.username ?? '' })"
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
        class="mt-4"
      >
        {{ $t('admin.users.revokeHint') }}
      </v-alert>
      <v-alert
        v-if="error !== ''"
        type="error"
        class="mt-4"
      >
        {{ error }}
      </v-alert>
    </template>
    <template #actions>
      <v-spacer />
      <v-btn @click="emit('closed')">
        {{ $t('admin.cancel') }}
      </v-btn>
      <v-btn
        color="primary"
        :disabled="!changed"
        :loading="saving"
        data-testid="save-roles-button"
        @click="onSave"
      >
        {{ $t('admin.save') }}
      </v-btn>
    </template>
  </CustomDialog>
</template>
