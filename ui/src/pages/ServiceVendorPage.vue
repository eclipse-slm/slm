<template>
  <base-page-header
    :title="$t('catalog.vendors.title')"
    :text="$t('catalog.vendors.text')"
    :back="{title: $t('catalog.title'), to: '/services/offerings'}"
  >
    <v-select
      v-if="vendors.length > 1"
      :model-value="vendor?.id"
      :items="vendors"
      item-title="name"
      item-value="id"
      :label="$t('catalog.vendors.select')"
      class="slm-vendor-select"
      hide-details
      @update:model-value="select"
    />
    <v-btn
      v-if="vendor"
      color="primary"
      prepend-icon="mdi-plus"
      @click="dialog = 'offering'"
    >
      {{ $t('catalog.vendors.addOffering') }}
    </v-btn>
  </base-page-header>

  <offerings-loader>
    <progress-circular v-if="!loaded" />
    <base-empty-state
      v-else-if="!vendor"
      icon="mdi-briefcase-outline"
      :title="$t(vendors.length > 0 ? 'catalog.vendors.choose' : 'catalog.vendors.none')"
      :text="$t(vendors.length > 0 ? 'catalog.vendors.chooseText' : 'catalog.vendors.noneText')"
    />
    <template v-else>
      <base-material-card :title="$t('catalog.vendors.offerings')">
        <progress-circular
          v-if="!offerings"
          size="40"
          width="4"
        />
        <service-offering-table
          v-else
          ref="offeringTable"
          :service-offerings="offerings"
          @service-offering-delete="toDelete = {offering: $event}"
          @service-offering-version-delete="toDelete = {version: $event}"
        />
      </base-material-card>

      <div class="slm-two">
        <base-material-card
          :title="$t('catalog.vendors.repositories')"
          :text="$t('catalog.vendors.repositoriesText')"
        >
          <template #after-heading>
            <v-btn
              prepend-icon="mdi-plus"
              @click="dialog = 'repository'"
            >
              {{ $t('catalog.vendors.addRepository') }}
            </v-btn>
          </template>
          <p
            v-if="repositories.length === 0"
            class="text-muted mb-0"
          >
            {{ $t('catalog.vendors.noRepositories') }}
          </p>
          <v-data-table
            v-else
            class="slm-stack"
            :headers="repositoryHeaders"
            :items="repositories"
            :hide-default-footer="repositories.length <= 10"
          >
            <template #item="{item}">
              <tr>
                <td><strong>{{ item.address }}</strong></td>
                <td :data-label="$t('catalog.wizard.username')">
                  {{ item.username }}
                </td>
                <td :data-label="$t('catalog.vendors.type')">
                  {{ $t(`catalog.vendors.types.${item.type}`) }}
                </td>
                <td class="text-right">
                  <v-btn
                    icon="mdi-delete-outline"
                    variant="text"
                    size="small"
                    :aria-label="$t('catalog.delete')"
                    @click="toDelete = {repository: item}"
                  />
                </td>
              </tr>
            </template>
          </v-data-table>
        </base-material-card>

        <div class="d-flex flex-column ga-5">
          <base-material-card
            :title="vendor.name"
            :avatar="getImageUrl(vendor.logo)"
            :icon="vendor.logo ? undefined : 'mdi-briefcase-outline'"
          >
            <template #after-heading>
              <v-btn
                prepend-icon="mdi-account-multiple-outline"
                @click="developersOf = vendor"
              >
                {{ $t('catalog.vendors.developers') }}
              </v-btn>
              <v-btn
                prepend-icon="mdi-pencil-outline"
                @click="dialog = 'vendor'"
              >
                {{ $t('buttons.Edit') }}
              </v-btn>
            </template>
            <p>{{ vendor.description }}</p>
            <p class="text-muted mono mb-0">
              {{ vendor.id }}
            </p>
          </base-material-card>
        </div>
      </div>

      <service-vendor-developers-table
        :service-vendor="developersOf"
        @closed="developersOf = null"
      />
      <service-offering-create-dialog
        :show="dialog === 'offering'"
        :service-vendor-id="vendor.id"
        @canceled="dialog = null"
        @selected="dialog = null"
      />
      <service-repository-create-dialog
        :show="dialog === 'repository'"
        @canceled="dialog = null"
        @confirmed="createRepository"
      />
      <service-vendor-create-or-edit-dialog
        :show="dialog === 'vendor'"
        edit-mode
        :service-vendor="vendor"
        @canceled="dialog = null"
        @confirmed="onVendorChanged"
      />
      <confirm-dialog
        :show="toDelete !== null"
        :title="$t(`catalog.vendors.deleteTitle.${deleteKind}`)"
        :text="$t(`catalog.vendors.deleteText.${deleteKind}`, {name: deleteName})"
        :confirm-button-label="$t('catalog.delete')"
        :cancel-button-label="$t('buttons.Cancel')"
        :confirm-loading="deleting"
        attention
        @canceled="toDelete = null"
        @confirmed="onDeleteConfirmed"
      />
    </template>
  </offerings-loader>
</template>

<script setup lang="ts">
import {computed, ref, shallowRef, useTemplateRef} from 'vue';
import {useI18n} from 'vue-i18n';
import logRequestError from '@/api/restApiHelper';
import type {ServiceOfferingDTOApi, ServiceVendor} from '@/api/service-management/client';
import ServiceManagementClient from '@/api/service-management/service-management-client';
import ConfirmDialog from '@/components/base/ConfirmDialog.vue';
import ProgressCircular from '@/components/base/ProgressCircular.vue';
import OfferingsLoader from '@/components/service_offerings/OfferingsLoader.vue';
import ServiceOfferingTable from '@/components/service_offerings/ServiceOfferingTable.vue';
import ServiceOfferingCreateDialog from '@/components/service_offerings/dialogs/ServiceOfferingCreateDialog.vue';
import ServiceRepositoryCreateDialog from '@/components/service_vendors/ServiceRepositoryCreateDialog.vue';
import ServiceVendorCreateOrEditDialog from '@/components/service_vendors/ServiceVendorCreateOrEditDialog.vue';
import ServiceVendorDevelopersTable from '@/components/service_vendors/ServiceVendorDevelopersTable.vue';
import {useServiceOfferingsStore} from '@/stores/serviceOfferingsStore';
import {useUserStore} from '@/stores/userStore';
import {errorMessage} from '@/utils/changeRequests';
import getImageUrl from '@/utils/imageUtil';
import {useToast} from '@/utils/toast';

interface Repository { id: string | null, address: string, username: string, password?: string, type: string }
interface ToDelete {
  offering?: ServiceOfferingDTOApi;
  version?: {id: string, serviceOfferingId: string, version: string};
  repository?: Repository;
}

const props = defineProps<{serviceVendorId?: string}>();

const {t} = useI18n();
const $toast = useToast();
const store = useServiceOfferingsStore();
const userStore = useUserStore();

const loaded = ref(false);
const vendors = ref<ServiceVendor[]>([]);
const vendor = ref<ServiceVendor>();
const offerings = ref<ServiceOfferingDTOApi[] | null>(null);
const repositories = ref<Repository[]>([]);
const dialog = ref<'offering' | 'repository' | 'vendor' | null>(null);
/** The dialog with the developers is open while it is set */
const developersOf = shallowRef<ServiceVendor | null>(null);
const toDelete = shallowRef<ToDelete | null>(null);
const deleting = ref(false);
const offeringTable = useTemplateRef<{updateExpanded: () => void}>('offeringTable');

const deleteKind = computed(() => Object.keys(toDelete.value ?? {offering: null})[0] as keyof ToDelete);
const deleteName = computed(() =>
  toDelete.value?.offering?.name ?? toDelete.value?.version?.version ?? toDelete.value?.repository?.address ?? '');
const repositoryHeaders = computed(() => [
  {title: t('catalog.vendors.address'), value: 'address', sortable: true},
  {title: t('catalog.wizard.username'), value: 'username'},
  {title: t('catalog.vendors.type'), value: 'type', sortable: true},
  {title: '', value: 'actions'},
]);

async function load() {
  try {
    await store.getServiceVendors();
    // The backend allows the same: administrators every vendor, others the vendors they develop for
    vendors.value = store.serviceVendors.filter(({id}) => userStore.mayManageVendor(id));
    // Nothing to choose with a single vendor, or for an administrator who develops for one
    const own = vendors.value.filter(({id}) => userStore.userGroups.includes(`/vendor_${id}`));
    const single = [vendors.value, own].find(list => list.length === 1);
    const id = props.serviceVendorId || single?.[0].id;
    if (id && vendors.value.some(other => other.id === id)) {
      select(id);
    }
  } catch (e) {
    logRequestError(e);
  } finally {
    loaded.value = true;
  }
}

function select(id?: string) {
  vendor.value = vendors.value.find(other => other.id === id);
  offerings.value = null;
  repositories.value = [];
  loadOfferings();
  loadRepositories();
}

async function loadOfferings() {
  const id = vendor.value!.id;
  try {
    const {data} = await ServiceManagementClient.serviceOfferingsApi.getServiceOfferings(false, id);
    if (id === vendor.value!.id) {
      offerings.value = data;
    }
  } catch (e) {
    logRequestError(e);
  }
}

async function loadRepositories() {
  const id = vendor.value!.id!;
  try {
    const {data} = await ServiceManagementClient.serviceRepositoriesApi.getRepositories(id);
    if (id === vendor.value!.id) {
      repositories.value = data as Repository[];
    }
  } catch (e) {
    logRequestError(e);
  }
}

async function createRepository(repository: Repository) {
  const api = ServiceManagementClient.serviceRepositoriesApi;
  const vendorId = vendor.value!.id!;
  try {
    await (repository.id
      ? api.createOrUpdateRepository(vendorId, repository.id, repository as never)
      : api.createRepository(vendorId, repository as never));
    $toast.info(t('catalog.vendors.repositoryCreated', {name: repository.address}));
    dialog.value = null;
    loadRepositories();
  } catch (e) {
    $toast.error([t('catalog.vendors.repositoryFailed', {name: repository.address}), errorMessage(e)].filter(Boolean).join(': '));
    logRequestError(e);
  }
}

async function onDeleteConfirmed() {
  const {offering, version, repository} = toDelete.value!;
  const name = deleteName.value;
  deleting.value = true;
  try {
    if (offering) {
      await ServiceManagementClient.serviceOfferingsApi.deleteServiceOffering(offering.id!);
      store.getServiceOfferings();
      loadOfferings();
    } else if (version) {
      await ServiceManagementClient.serviceOfferingVersionsApi.deleteServiceOfferingVersion(version.serviceOfferingId, version.id);
      store.getServiceOfferings();
      offeringTable.value?.updateExpanded();
    } else if (repository) {
      await ServiceManagementClient.serviceRepositoriesApi.deleteRepository(vendor.value!.id!, repository.id!);
      loadRepositories();
    }
    $toast.info(t('catalog.vendors.deleted', {name}));
    toDelete.value = null;
  } catch (e) {
    $toast.error([t('catalog.vendors.deleteFailed', {name}), errorMessage(e)].filter(Boolean).join(': '));
    logRequestError(e);
  } finally {
    deleting.value = false;
  }
}

function onVendorChanged(changed: ServiceVendor) {
  dialog.value = null;
  vendors.value = vendors.value.map(other => other.id === changed.id ? changed : other);
  vendor.value = changed;
}

load();
</script>

<style lang="scss">
.slm-vendor-select { flex: 0 1 280px; min-width: 200px; }
</style>
