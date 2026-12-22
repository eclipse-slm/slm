<script setup lang="ts">
import { computed, onMounted, ref } from 'vue';
import { useI18n } from 'vue-i18n';
import PlatformManagementClient, { type UserGroup } from '@/api/platform-management/platform-management-client';
import CustomDialog from '@/components/base/CustomDialog.vue';
import ConfirmDialog from '@/components/base/ConfirmDialog.vue';
import RowActionsMenu from '@/components/tables/RowActionsMenu.vue';
import { apiErrorMessage } from '@/utils/apiError';
import { stackedCells } from '@/utils/stackedCells';
import { useToast } from '@/utils/toast';

const { t } = useI18n();
const $toast = useToast();

const NAME_PATTERN = /^[a-z0-9][a-z0-9-]{0,62}$/;

const groups = ref<UserGroup[]>([]);
const knownUsernames = ref<string[]>([]);
const loading = ref(false);

const headers = computed(() => [
  { title: t('admin.name'), key: 'name' },
  { title: t('admin.groups.path'), key: 'path' },
  { title: t('admin.description'), key: 'description' },
  { title: t('admin.groups.members'), key: 'members', sortable: false },
  { title: '', key: 'actions', sortable: false, align: 'end' as const },
]);

const rowActions = (group: UserGroup) => [
  { key: 'members', title: t('admin.groups.manage'), icon: 'mdi-account-multiple-plus', onClick: () => { memberGroupName.value = group.name; } },
  { key: 'delete', title: t('admin.delete'), icon: 'mdi-delete', color: 'error', onClick: () => askDelete(group) },
];

// --- create ---
const showCreate = ref(false);
const createName = ref('');
const createDescription = ref('');
const createInProgress = ref(false);

const createNameError = computed(() => {
  if (createName.value === '' || NAME_PATTERN.test(createName.value)) {
    return '';
  }
  return t('admin.groups.nameRule');
});
const createValid = computed(() => NAME_PATTERN.test(createName.value) && createDescription.value.length <= 255);

// --- members ---
const memberGroupName = ref<string | null>(null);
const memberGroup = computed(() => groups.value.find(g => g.name === memberGroupName.value));
const memberToAdd = ref<string | null>(null);
const memberInProgress = ref(false);
const addableUsernames = computed(() =>
  knownUsernames.value.filter(u => !memberGroup.value?.members.includes(u)));

// --- delete ---
const groupToDelete = ref<UserGroup | null>(null);
const deleteInProgress = ref(false);
const deleteError = ref('');

async function loadGroups() {
  loading.value = true;
  try {
    groups.value = await PlatformManagementClient.getUserGroups();
  } catch (e) {
    $toast.error(apiErrorMessage(e, t('admin.groups.loadFailed')));
  } finally {
    loading.value = false;
  }
}

async function loadUsernames() {
  try {
    const users = await PlatformManagementClient.getUsers();
    knownUsernames.value = users.map(u => u.username).sort();
  } catch {
    // Members can still be entered by name (service accounts), only the suggestions are missing
    knownUsernames.value = [];
  }
}

function openCreate() {
  createName.value = '';
  createDescription.value = '';
  showCreate.value = true;
}

async function onCreate() {
  if (!createValid.value) {
    return;
  }
  createInProgress.value = true;
  try {
    const name = createName.value.trim();
    await PlatformManagementClient.createUserGroup({
      name,
      description: createDescription.value.trim() || undefined,
    });
    $toast.info(t('admin.groups.created', { name }));
    showCreate.value = false;
    await loadGroups();
  } catch (e) {
    $toast.error(apiErrorMessage(e, t('admin.groups.createFailed')));
  } finally {
    createInProgress.value = false;
  }
}

async function onAddMember() {
  const username = memberToAdd.value?.trim();
  if (!memberGroup.value || !username) {
    return;
  }
  memberInProgress.value = true;
  try {
    await PlatformManagementClient.addUserGroupMember(memberGroup.value.name, username);
    memberToAdd.value = null;
    await loadGroups();
  } catch (e) {
    $toast.error(apiErrorMessage(e, t('admin.groups.addMemberFailed', { name: username })));
  } finally {
    memberInProgress.value = false;
  }
}

async function onRemoveMember(username: string) {
  if (!memberGroup.value) {
    return;
  }
  memberInProgress.value = true;
  try {
    await PlatformManagementClient.removeUserGroupMember(memberGroup.value.name, username);
    await loadGroups();
  } catch (e) {
    $toast.error(apiErrorMessage(e, t('admin.groups.removeMemberFailed', { name: username })));
  } finally {
    memberInProgress.value = false;
  }
}

function askDelete(group: UserGroup) {
  deleteError.value = '';
  groupToDelete.value = group;
}

async function onDeleteConfirmed() {
  if (!groupToDelete.value) {
    return;
  }
  deleteInProgress.value = true;
  deleteError.value = '';
  try {
    await PlatformManagementClient.deleteUserGroup(groupToDelete.value.name);
    $toast.info(t('admin.groups.deleted', { name: groupToDelete.value.name }));
    groupToDelete.value = null;
    await loadGroups();
  } catch (e) {
    // 409: the group still owns objects; 503: RM/SM could not be asked. The dialog stays open with the reason.
    deleteError.value = apiErrorMessage(e, t('admin.groups.deleteFailed'));
  } finally {
    deleteInProgress.value = false;
  }
}

onMounted(() => {
  loadGroups();
  loadUsernames();
});

defineExpose({ add: openCreate });
</script>

<template>
  <div>
    <base-empty-state
      v-if="!loading && groups.length === 0"
      icon="mdi-account-group-outline"
      :title="$t('admin.groups.empty')"
      :text="$t('admin.groups.emptyText')"
    />
    <base-material-card v-else>
      <v-data-table
        class="slm-stack"
        :headers="headers"
        :items="groups"
        :loading="loading"
        :items-per-page="25"
        :hide-default-footer="groups.length <= 25"
        :cell-props="stackedCells"
        item-value="name"
      >
        <template #item.name="{ item }">
          <b>{{ item.name }}</b>
        </template>
        <template #item.path="{ item }">
          <span class="mono">{{ item.path }}</span>
        </template>
        <template #item.members="{ item }">
          {{ item.members.join(', ') || $t('admin.groups.noMembers') }}
        </template>
        <template #item.actions="{ item }">
          <RowActionsMenu :items="rowActions(item)" />
        </template>
      </v-data-table>
    </base-material-card>

    <CustomDialog
      :show="showCreate"
      :title="$t('admin.groups.add')"
      width="500"
      @canceled="showCreate = false"
    >
      <template #content>
        <v-text-field
          v-model="createName"
          :label="$t('admin.name')"
          :error-messages="createNameError"
          :hint="$t('admin.groups.nameHint', { example: createName || '…' })"
          persistent-hint
          autofocus
        />
        <v-text-field
          v-model="createDescription"
          :label="$t('admin.description')"
          counter="255"
          class="mt-2"
        />
      </template>
      <template #actions>
        <v-spacer />
        <v-btn @click="showCreate = false">
          {{ $t('admin.cancel') }}
        </v-btn>
        <v-btn
          color="primary"
          :disabled="!createValid"
          :loading="createInProgress"
          @click="onCreate"
        >
          {{ $t('admin.add') }}
        </v-btn>
      </template>
    </CustomDialog>

    <CustomDialog
      :show="memberGroup !== undefined"
      :title="$t('admin.groups.membersOf', { name: memberGroup?.name ?? '' })"
      width="600"
      @canceled="memberGroupName = null"
    >
      <template #content>
        <div class="d-flex align-center ga-2">
          <v-combobox
            v-model="memberToAdd"
            :items="addableUsernames"
            :label="$t('admin.groups.addMember')"
            :hint="$t('admin.groups.addMemberHint')"
            persistent-hint
            clearable
            class="flex-grow-1"
          />
          <v-btn
            color="primary"
            :disabled="!memberToAdd"
            :loading="memberInProgress"
            @click="onAddMember"
          >
            {{ $t('admin.add') }}
          </v-btn>
        </div>
        <div class="mt-4">
          <v-chip
            v-for="member in memberGroup?.members ?? []"
            :key="member"
            closable
            class="mr-1 mb-1"
            @click:close="onRemoveMember(member)"
          >
            {{ member }}
          </v-chip>
          <span
            v-if="(memberGroup?.members ?? []).length === 0"
            class="text-muted"
          >{{ $t('admin.groups.noMembers') }}</span>
        </div>
        <div class="text-caption text-muted mt-4">
          {{ $t('admin.groups.tokenHint') }}
        </div>
      </template>
      <template #actions>
        <v-spacer />
        <v-btn @click="memberGroupName = null">
          {{ $t('admin.close') }}
        </v-btn>
      </template>
    </CustomDialog>

    <ConfirmDialog
      :show="groupToDelete !== null"
      :title="$t('admin.groups.deleteTitle')"
      :confirm-button-label="$t('admin.delete')"
      :cancel-button-label="$t('admin.cancel')"
      :confirm-loading="deleteInProgress"
      :attention="true"
      @canceled="groupToDelete = null"
      @confirmed="onDeleteConfirmed"
    >
      <template #content>
        <p>
          {{ $t('admin.groups.deleteText', { name: groupToDelete?.name }) }}
        </p>
        <v-alert
          v-if="deleteError"
          type="error"
          class="mt-4"
          data-testid="delete-group-error"
        >
          {{ deleteError }}
        </v-alert>
      </template>
    </ConfirmDialog>
  </div>
</template>
