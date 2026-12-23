<template>
  <admin-section name="users">
    <template #actions>
      <v-btn
        v-if="activeTab === 'groups'"
        color="primary"
        prepend-icon="mdi-plus"
        data-testid="create-group-button"
        @click="groupsPanel?.add()"
      >
        {{ $t('admin.groups.add') }}
      </v-btn>
      <template v-else>
        <v-btn
          v-if="selectedUsernames.length > 0"
          color="error"
          variant="tonal"
          prepend-icon="mdi-delete-outline"
          @click="askDelete"
        >
          {{ $t('admin.users.deleteSelected', {count: selectedUsernames.length}, selectedUsernames.length) }}
        </v-btn>
        <v-btn
          color="primary"
          prepend-icon="mdi-plus"
          @click="showCreateDialog = true"
        >
          {{ $t('admin.users.add') }}
        </v-btn>
      </template>
    </template>

    <v-tabs v-model="activeTab">
      <v-tab value="users">
        {{ $t('admin.users.tabUsers') }}
      </v-tab>
      <v-tab value="groups">
        {{ $t('admin.users.tabGroups') }}
      </v-tab>
    </v-tabs>

    <user-groups-panel
      v-if="activeTab === 'groups'"
      ref="groupsPanel"
    />
    <template v-else>
      <v-text-field
        v-model="search"
        class="user-search"
        :label="$t('admin.search')"
        prepend-inner-icon="mdi-magnify"
        density="compact"
        clearable
        hide-details
      />
      <base-material-card>
        <v-data-table
          v-model="selectedUsernames"
          class="slm-stack"
          :headers="headers"
          :items="users"
          :loading="loading"
          :search="search ?? ''"
          :items-per-page="25"
          :hide-default-footer="users.length <= 25"
          :cell-props="stackedCells"
          :no-data-text="$t('admin.noMatch')"
          item-value="username"
          show-select
        >
          <template #item.username="{ item }">
            <b>{{ item.username }}</b>
          </template>
          <template #item.roles="{ item }">
            <v-chip
              v-for="role in item.roles"
              :key="role"
              size="small"
              class="mr-1"
            >
              {{ role }}
            </v-chip>
            <span
              v-if="item.roles.length === 0"
              class="text-muted"
            >{{ $t('admin.users.noRoles') }}</span>
          </template>
          <template #item.actions="{ item }">
            <v-btn
              icon="mdi-account-key-outline"
              variant="text"
              size="small"
              :title="$t('admin.users.editRoles')"
              :data-testid="`edit-roles-${item.username}`"
              @click="userToEditRoles = item"
            />
          </template>
        </v-data-table>
      </base-material-card>
    </template>

    <user-create-dialog
      :show="showCreateDialog"
      :assignable-roles="assignableRoles"
      @canceled="showCreateDialog = false"
      @created="showCreateDialog = false; loadUsers()"
    />
    <user-roles-dialog
      :user="userToEditRoles"
      :assignable-roles="assignableRoles"
      @closed="userToEditRoles = null"
      @saved="userToEditRoles = null; loadUsers()"
    />
    <confirm-dialog
      :show="showDeleteDialog"
      attention
      width="500"
      :title="$t('admin.users.deleteTitle')"
      :confirm-button-label="$t('admin.delete')"
      :cancel-button-label="$t('admin.cancel')"
      :confirm-loading="deleting"
      @canceled="showDeleteDialog = false"
      @confirmed="onDelete"
    >
      <template #content>
        <p>{{ $t('admin.users.deleteText', {names: selectedUsernames.join(', ')}) }}</p>
        <p class="text-muted">
          {{ $t('admin.users.deleteHint') }}
        </p>
        <v-alert
          v-if="deleteErrors.length > 0"
          type="error"
          data-testid="delete-user-error"
        >
          <div
            v-for="error in deleteErrors"
            :key="error"
          >
            {{ error }}
          </div>
        </v-alert>
      </template>
    </confirm-dialog>
  </admin-section>
</template>

<script setup lang="ts">
import {computed, ref} from 'vue';
import {useI18n} from 'vue-i18n';
import PlatformManagementClient, {type UserOverviewResponse} from '@/api/platform-management/platform-management-client';
import AdminSection from '@/components/admin/AdminSection.vue';
import UserCreateDialog from '@/components/admin/UserCreateDialog.vue';
import UserGroupsPanel from '@/components/admin/UserGroupsPanel.vue';
import UserRolesDialog from '@/components/admin/UserRolesDialog.vue';
import ConfirmDialog from '@/components/base/ConfirmDialog.vue';
import {apiErrorMessage} from '@/utils/apiError';
import {stackedCells} from '@/utils/stackedCells';
import {useToast} from '@/utils/toast';

const {t} = useI18n();
const $toast = useToast();

const activeTab = ref('users');
const groupsPanel = ref<InstanceType<typeof UserGroupsPanel>>();
const users = ref<UserOverviewResponse[]>([]);
const loading = ref(false);
const search = ref<string | null>('');
const assignableRoles = ref<string[]>([]);
const userToEditRoles = ref<UserOverviewResponse | null>(null);
const showCreateDialog = ref(false);
const selectedUsernames = ref<string[]>([]);
const showDeleteDialog = ref(false);
const deleting = ref(false);
const deleteErrors = ref<string[]>([]);

const headers = computed(() => [
  {title: t('admin.users.username'), key: 'username'},
  {title: t('admin.users.firstName'), key: 'firstName'},
  {title: t('admin.users.lastName'), key: 'lastName'},
  {title: t('admin.users.email'), key: 'email'},
  {title: t('admin.users.roles'), key: 'roles', sortable: false},
  {title: '', key: 'actions', sortable: false, align: 'end' as const},
]);

async function loadUsers() {
  loading.value = true;
  try {
    users.value = await PlatformManagementClient.getUsers();
  } catch (e) {
    $toast.error(apiErrorMessage(e, t('admin.users.loadFailed')));
  } finally {
    loading.value = false;
  }
}

function askDelete() {
  deleteErrors.value = [];
  showDeleteDialog.value = true;
}

async function onDelete() {
  deleting.value = true;
  deleteErrors.value = [];
  const failed: string[] = [];
  for (const username of selectedUsernames.value) {
    try {
      await PlatformManagementClient.deleteUser(username);
    } catch (e) {
      failed.push(username);
      // 409: the user still owns objects, the message names them
      deleteErrors.value.push(apiErrorMessage(e, t('admin.users.deleteFailed', {name: username})));
    }
  }
  const count = selectedUsernames.value.length - failed.length;
  if (count > 0) {
    $toast.info(t('admin.users.deleted', {count}, count));
  }
  selectedUsernames.value = failed;
  showDeleteDialog.value = failed.length > 0;
  deleting.value = false;
  await loadUsers();
}

loadUsers();
PlatformManagementClient.getAssignableRoles()
  .then(roles => { assignableRoles.value = roles; })
  .catch(e => $toast.error(apiErrorMessage(e, t('admin.users.rolesLoadFailed'))));
</script>

<style scoped>
.user-search { max-width: 380px; width: 100%; }
</style>
