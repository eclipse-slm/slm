<template>
  <CustomDialog
    :show="serviceVendor !== null"
    width="800"
    :title="$t('admin.developers.title', {name: serviceVendor?.name})"
    @canceled="emit('closed')"
  >
    <template #content>
      <p class="text-muted mt-0">
        {{ $t('admin.developers.intro') }}
        <template v-if="!userStore.isAdmin">
          {{ $t('admin.developers.adminsOnly') }}
        </template>
      </p>
      <div
        v-if="userStore.isAdmin"
        class="d-flex flex-wrap align-center ga-3 mb-4"
      >
        <v-autocomplete
          v-model="chosen"
          class="developer-select"
          :items="available"
          :label="$t('admin.developers.add')"
          item-title="username"
          return-object
          multiple
          chips
          closable-chips
          hide-details
        />
        <v-btn
          color="primary"
          :disabled="chosen.length === 0"
          :loading="adding"
          @click="addChosen"
        >
          {{ $t('admin.add') }}
        </v-btn>
      </div>
      <v-alert
        v-if="failed"
        type="error"
      >
        {{ $t('admin.developers.loadFailed') }}
      </v-alert>
      <v-data-table
        v-else
        class="slm-stack"
        :headers="headers"
        :items="developers"
        :loading="loading"
        :hide-default-footer="developers.length <= 10"
        :cell-props="stackedCells"
        :no-data-text="$t('admin.developers.empty')"
        item-value="id"
      >
        <template #item.actions="{ item }">
          <v-btn
            icon="mdi-account-remove-outline"
            variant="text"
            size="small"
            color="error"
            :title="$t(developers.length === 1 ? 'admin.developers.last' : 'admin.developers.remove')"
            @click="remove(item)"
          />
        </template>
      </v-data-table>
    </template>
    <template #actions>
      <v-spacer />
      <v-btn @click="emit('closed')">
        {{ $t('admin.close') }}
      </v-btn>
    </template>
  </CustomDialog>
</template>

<script setup lang="ts">
import {computed, ref, watch} from 'vue';
import {useI18n} from 'vue-i18n';
import logRequestError from '@/api/restApiHelper';
import type {ServiceVendor, ServiceVendorDeveloper, User} from '@/api/service-management/client';
import ServiceManagementClient from '@/api/service-management/service-management-client';
import CustomDialog from '@/components/base/CustomDialog.vue';
import {useUserStore} from '@/stores/userStore';
import {apiErrorMessage} from '@/utils/apiError';
import {stackedCells} from '@/utils/stackedCells';
import {useToast} from '@/utils/toast';
import updateToken from '@/utils/updateToken';

const props = defineProps<{
  /** The dialog is open while it is set */
  serviceVendor: ServiceVendor | null;
}>();
const emit = defineEmits<{closed: []}>();

const {t} = useI18n();
const $toast = useToast();
// Only admins add and remove developers
const userStore = useUserStore();
const vendorsApi = ServiceManagementClient.serviceVendorsApi;

const users = ref<User[]>([]);
const developers = ref<ServiceVendorDeveloper[]>([]);
const chosen = ref<User[]>([]);
const loading = ref(false);
const failed = ref(false);
const adding = ref(false);

const available = computed(() => users.value.filter(user => !developers.value.some(({id}) => id === user.id)));
const headers = computed(() => [
  {title: t('admin.developers.username'), key: 'username'},
  {title: t('admin.developers.fullName'), key: 'fullName', value: (user: ServiceVendorDeveloper) => [user.firstName, user.lastName].filter(Boolean).join(' ')},
  {title: t('admin.developers.email'), key: 'email'},
  ...(userStore.isAdmin ? [{title: '', key: 'actions', sortable: false, align: 'end' as const}] : []),
]);

watch(() => props.serviceVendor, vendor => {
  developers.value = [];
  chosen.value = [];
  if (vendor) {
    loadDevelopers();
    if (userStore.isAdmin) {
      ServiceManagementClient.usersApi.getUsers().then(({data}) => { users.value = data; }).catch(logRequestError);
    }
  }
}, {immediate: true});

async function loadDevelopers() {
  loading.value = true;
  failed.value = false;
  try {
    developers.value = (await vendorsApi.getDevelopersOfServiceVendor(props.serviceVendor!.id!)).data;
  } catch (e) {
    logRequestError(e);
    failed.value = true;
  } finally {
    loading.value = false;
  }
}

async function addChosen() {
  adding.value = true;
  const failedUsers: User[] = [];
  for (const user of chosen.value) {
    try {
      await vendorsApi.addDeveloperToServiceVendor(props.serviceVendor!.id!, user.id!);
      $toast.info(t('admin.developers.added', {name: user.username}));
    } catch (e) {
      logRequestError(e);
      failedUsers.push(user);
      $toast.error(apiErrorMessage(e, t('admin.developers.addFailed', {name: user.username})));
    }
  }
  chosen.value = failedUsers;
  adding.value = false;
  updateToken(); // Update the token, as membership in a service vendor is determined via the groups claim in the token
  await loadDevelopers();
}

async function remove(developer: ServiceVendorDeveloper) {
  if (developers.value.length === 1) {
    $toast.warning(t('admin.developers.last'));
    return;
  }
  try {
    await vendorsApi.removeDeveloperFromServiceVendor(props.serviceVendor!.id!, developer.id!);
    $toast.info(t('admin.developers.removed', {name: developer.username}));
    await loadDevelopers();
  } catch (e) {
    logRequestError(e);
    $toast.error(apiErrorMessage(e, t('admin.developers.removeFailed', {name: developer.username})));
  }
}
</script>

<style scoped>
.developer-select { flex: 1 1 260px; }
</style>
