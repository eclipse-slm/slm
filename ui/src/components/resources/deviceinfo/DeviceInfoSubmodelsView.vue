<template>
  <div>
    <div v-if="loading">
      <progress-circular />
    </div>

    <div v-else>
      <v-data-table
        v-if="submodels.length > 0"
        :items="submodels"
        :headers="headers"
        item-value="id"
      >
        <template #item.idShort="{ item }">
          {{ item.idShort }}
        </template>
        <template #item.id="{ item }">
          {{ item.id }}
        </template>
        <template #item.semanticId="{ item }">
          <div v-if="item.semanticId">
            {{ item.semanticId.keys[0].value }}
          </div>
        </template>
        <template #item.actions="{ item }">
          <RowActionsMenu :items="rowActions(item)" />
        </template>
      </v-data-table>

      <div v-else>
        <v-alert
          variant="outlined"
          type="info"
        >
          {{ $t('devices.submodels.none') }}
        </v-alert>
      </div>
    </div>

    <div class="d-flex flex-wrap align-center ga-3 mt-4">
      <v-file-input
        v-model="file"
        class="slm-aasx-file"
        accept=".aasx"
        :label="$t('devices.submodels.selectFile')"
        prepend-icon=""
        prepend-inner-icon="mdi-paperclip"
        hide-details
      />
      <v-btn
        prepend-icon="mdi-upload"
        :disabled="!file"
        :loading="uploading"
        @click="addSubmodels"
      >
        {{ $t('devices.submodels.upload') }}
      </v-btn>
    </div>
    <confirm-dialog
      :show="submodelToDelete !== undefined"
      :title="$t('devices.submodels.deleteTitle', {name: submodelToDelete?.idShort ?? ''})"
      :text="$t('devices.submodels.deleteText')"
      :confirm-button-label="$t('devices.delete')"
      :cancel-button-label="$t('devices.cancel')"
      @confirmed="deleteSubmodel(submodelToDelete)"
      @canceled="submodelToDelete = undefined"
    />
  </div>
</template>

<script setup lang="ts">
import {ref, onMounted, computed} from 'vue'
import {useI18n} from 'vue-i18n'
import RowActionsMenu from '@/components/tables/RowActionsMenu.vue'
import ConfirmDialog from '@/components/base/ConfirmDialog.vue'
import ResourceManagementClient from "@/api/resource-management/resource-management-client";
import {AssetAdministrationShellDescriptor, SubmodelDescriptor} from "@/api/resource-management/client";
import ProgressCircular from "@/components/base/ProgressCircular.vue";
import {useEnvStore} from "@/stores/environmentStore";
import {apiErrorMessage} from "@/utils/apiError";
import {useToast} from "@/utils/toast";

const props = defineProps({
  resourceId: {
    type: String,
    default: ""
  }
})

const envStore = useEnvStore();
const {t} = useI18n();
const $toast = useToast();

const aasDescriptor = ref<AssetAdministrationShellDescriptor>({})
const submodels = ref<SubmodelDescriptor[]>([]);
const submodelToDelete = ref<string|undefined>(undefined)
const file = ref<File|undefined>(undefined)
const uploading = ref(false)
const aasGuiUrl = envStore.basyxAasGuiUrl;
const headers = computed(() => [
  { title: t('devices.submodels.idShort'), value: 'idShort', sortable: true, width: '25%' },
  { title: t('devices.submodels.id'), value: 'id', sortable: true, width: '30%' },
  { title: t('devices.submodels.semanticId'), value: 'semanticId', sortable: true, width: '30%' },
  { title: t('devices.actions'), value: 'actions', sortable: false, width: '15%', align: 'center' },
])

const rowActions = (item: SubmodelDescriptor) => [
  {
    key: 'open',
    title: t('devices.submodels.open'),
    icon: 'mdi-open-in-new',
    hidden: !aasDescriptor.value?.endpoints,
    onClick: () => window.open(`${aasGuiUrl}/?aas=${aasDescriptor.value.endpoints[0].protocolInformation.href}&path=${item.endpoints[0].protocolInformation.href}`, '_blank'),
  },
  { key: 'delete', title: t('devices.delete'), icon: 'mdi-delete', color: 'error', onClick: () => { submodelToDelete.value = item; } },
]

const loading_aasDescriptor = ref(true);
const loading_submodels = ref(true);
const loading = computed(() => loading_aasDescriptor.value && loading_submodels);
const loadData = () => {
  // Get aas descriptor
  ResourceManagementClient.aasApi.getResourceAasDescriptor(props.resourceId).then(response => {
    aasDescriptor.value = response.data
  }).catch(() => {
    aasDescriptor.value = {};

  }).finally(() => {
    loading_aasDescriptor.value = false
  })

  // Get submodels
  ResourceManagementClient.submodelsApi.getResourceSubmodels(props.resourceId).then(response => {
    if (response.data && response.data.length === 1 && Object.keys(response.data).length === 0) {
      return
    }
    // the generated client declares the response as string, the endpoint returns a list of submodel descriptors
    submodels.value = response.data as unknown as SubmodelDescriptor[]

  }).catch((e) => {
    console.log(e)
    submodels.value = []
  }).finally(() => {
    loading_submodels.value = false
  })
}

const deleteSubmodel = (submodel) => {
  const submodelIdBase64Encoded = btoa(submodel.id);
  ResourceManagementClient.submodelsApi.deleteSubmodel(props.resourceId, submodelIdBase64Encoded).then(() => {
    loadData()
    submodelToDelete.value = undefined
  }).catch((e) => {
    console.log(e)
  })
}

const addSubmodels = async () => {
  if (!file.value) {
    return
  }
  uploading.value = true
  try {
    await ResourceManagementClient.submodelsApi.addSubmodels(props.resourceId, file.value)
    file.value = undefined
    loadData()
  } catch (e) {
    $toast.error(apiErrorMessage(e, t('devices.submodels.uploadFailed')))
  } finally {
    uploading.value = false
  }
}

onMounted(() => {
  loadData()
})
</script>

<style scoped>
.slm-aasx-file { flex: 0 1 420px; min-width: 220px; }
</style>
