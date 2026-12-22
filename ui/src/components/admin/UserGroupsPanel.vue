<script setup lang="ts">
import { computed, onMounted, ref } from 'vue';
import PlatformManagementClient, { type UserGroup } from '@/api/platform-management/platform-management-client';
import CustomDialog from '@/components/base/CustomDialog.vue';
import ConfirmDialog from '@/components/base/ConfirmDialog.vue';
import { useToast } from '@/utils/toast';

const $toast = useToast();

const NAME_PATTERN = /^[a-z0-9][a-z0-9-]{0,62}$/;

const groups = ref<UserGroup[]>([]);
const knownUsernames = ref<string[]>([]);
const loading = ref(false);

const headers = [
  { title: 'Name', key: 'name', sortable: true },
  { title: 'Owner group path', key: 'path', sortable: true },
  { title: 'Description', key: 'description', sortable: true },
  { title: 'Members', key: 'members', sortable: false },
  { title: '', key: 'actions', sortable: false, align: 'end' as const },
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
  return "Lower case letters, digits and '-', must start with a letter or digit (at most 63 characters)";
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

function errorMessage(error: unknown, fallback: string): string {
  const data = (error as { response?: { data?: unknown } })?.response?.data;
  if (typeof data === 'string' && data !== '') {
    return data;
  }
  const message = (data as { message?: string } | undefined)?.message;
  return message ?? fallback;
}

async function loadGroups() {
  loading.value = true;
  try {
    groups.value = await PlatformManagementClient.getUserGroups();
  } catch (e) {
    $toast.error(errorMessage(e, 'Failed to load groups'));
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
    $toast.info(`Group '${name}' created`);
    showCreate.value = false;
    await loadGroups();
  } catch (e) {
    $toast.error(errorMessage(e, 'Failed to create group'));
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
    $toast.error(errorMessage(e, `Failed to add '${username}'`));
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
    $toast.error(errorMessage(e, `Failed to remove '${username}'`));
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
    $toast.info(`Group '${groupToDelete.value.name}' deleted`);
    groupToDelete.value = null;
    await loadGroups();
  } catch (e) {
    // 409: the group still owns objects; 503: RM/SM could not be asked. The dialog stays open with the reason.
    deleteError.value = errorMessage(e, 'Failed to delete group');
  } finally {
    deleteInProgress.value = false;
  }
}

onMounted(() => {
  loadGroups();
  loadUsernames();
});
</script>

<template>
  <div>
    <div class="d-flex justify-end mb-4">
      <v-btn
        color="secondary"
        prepend-icon="mdi-plus"
        data-testid="create-group-button"
        @click="openCreate"
      >
        Create group
      </v-btn>
    </div>

    <v-data-table
      :headers="headers"
      :items="groups"
      :loading="loading"
      item-value="name"
      no-data-text="No shared groups"
    >
      <template #item.members="{ item }">
        <v-chip
          v-for="member in item.members"
          :key="member"
          size="small"
          class="mr-1"
        >
          {{ member }}
        </v-chip>
        <span
          v-if="item.members.length === 0"
          class="text-medium-emphasis"
        >-</span>
      </template>
      <template #item.actions="{ item }">
        <v-btn
          icon="mdi-account-multiple-plus"
          variant="text"
          title="Manage members"
          @click="memberGroupName = item.name"
        />
        <v-btn
          icon="mdi-delete"
          variant="text"
          title="Delete group"
          @click="askDelete(item)"
        />
      </template>
    </v-data-table>

    <CustomDialog
      :show="showCreate"
      title="Create group"
      width="500"
      @canceled="showCreate = false"
    >
      <template #content>
        <v-text-field
          v-model="createName"
          label="Name"
          :error-messages="createNameError"
          hint="Becomes the owner group /userGroups/<name>"
          persistent-hint
          autofocus
        />
        <v-text-field
          v-model="createDescription"
          label="Description"
          counter="255"
          class="mt-2"
        />
      </template>
      <template #actions>
        <v-spacer />
        <v-btn @click="showCreate = false">
          Cancel
        </v-btn>
        <v-btn
          color="primary"
          :disabled="!createValid"
          :loading="createInProgress"
          @click="onCreate"
        >
          Create
        </v-btn>
      </template>
    </CustomDialog>

    <CustomDialog
      :show="memberGroup !== undefined"
      :title="`Members of ${memberGroup?.name ?? ''}`"
      width="600"
      @canceled="memberGroupName = null"
    >
      <template #content>
        <div class="d-flex align-center ga-2">
          <v-combobox
            v-model="memberToAdd"
            :items="addableUsernames"
            label="Add user or service account"
            hint="e.g. a username or service-account-<client id>"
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
            Add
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
            class="text-medium-emphasis"
          >No members</span>
        </div>
        <div class="text-caption text-medium-emphasis mt-4">
          Changes apply with the next token of the member.
        </div>
      </template>
      <template #actions>
        <v-spacer />
        <v-btn @click="memberGroupName = null">
          Close
        </v-btn>
      </template>
    </CustomDialog>

    <ConfirmDialog
      :show="groupToDelete !== null"
      title="Delete group"
      confirm-button-label="Delete"
      cancel-button-label="Cancel"
      :confirm-loading="deleteInProgress"
      :attention="true"
      @canceled="groupToDelete = null"
      @confirmed="onDeleteConfirmed"
    >
      <template #content>
        <p>
          Delete the group '{{ groupToDelete?.name }}'? A group can only be deleted when it no longer owns any objects.
        </p>
        <v-alert
          v-if="deleteError"
          type="error"
          variant="tonal"
          class="mt-4"
          data-testid="delete-group-error"
        >
          {{ deleteError }}
        </v-alert>
      </template>
    </ConfirmDialog>
  </div>
</template>
