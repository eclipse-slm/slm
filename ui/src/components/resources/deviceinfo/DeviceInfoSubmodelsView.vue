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
          {{ 'No submodels found.' }}
        </v-alert>
      </div>
    </div>

    <v-row class="align-center">
      <v-col>
        <v-file-input
          v-model="file"
          accept=".aasx"
          :placeholder="'Select .aasx file'"
          variant="underlined"
        />
      </v-col>
      <v-col>
        <v-btn
          color="info"
          :disabled="!file"
          @click="addSubmodels"
        >
          <v-icon
            icon="mdi-upload"
            color="white"
          />
        </v-btn>
      </v-col>
    </v-row>
    <confirm-dialog
      :show="submodelToDelete !== undefined"
      :title="'Delete submodel ' + (submodelToDelete == null ? '' : submodelToDelete.idShort)"
      text="Do you want to delete this submodel?"
      @confirmed="deleteSubmodel(submodelToDelete)"
      @canceled="submodelToDelete = null"
    />
  </div>
</template>

<script setup lang="ts">
import {ref, onMounted, computed} from 'vue'
import RowActionsMenu from '@/components/tables/RowActionsMenu.vue'
import ConfirmDialog from '@/components/base/ConfirmDialog.vue'
import ResourceManagementClient from "@/api/resource-management/resource-management-client";
import {AssetAdministrationShellDescriptor, SubmodelDescriptor} from "@/api/resource-management/client";
import ProgressCircular from "@/components/base/ProgressCircular.vue";
import {useEnvStore} from "@/stores/environmentStore";

const props = defineProps({
  resourceId: {
    type: String,
    default: ""
  }
})

const envStore = useEnvStore();

const aasDescriptor = ref<AssetAdministrationShellDescriptor>({})
const submodels = ref<SubmodelDescriptor[]>([]);
const submodelToDelete = ref<string|undefined>(undefined)
const file = ref<File|undefined>(undefined)
const aasGuiUrl = envStore.basyxAasGuiUrl;
const headers = [
  { title: 'Id Short', value: 'idShort', sortable: true, width: '25%' },
  { title: 'Id', value: 'id', sortable: true, width: '30%' },
  { title: 'Semantic Id', value: 'semanticId', sortable: true, width: '30%' },
  { title: 'Actions', value: 'actions', sortable: false, width: '15%', align: 'center' },
]

const rowActions = (item: SubmodelDescriptor) => [
  {
    key: 'open',
    title: 'Open in AAS GUI',
    icon: 'mdi-open-in-new',
    hidden: !aasDescriptor.value?.endpoints,
    onClick: () => window.open(`${aasGuiUrl}/?aas=${aasDescriptor.value.endpoints[0].protocolInformation.href}&path=${item.endpoints[0].protocolInformation.href}`, '_blank'),
  },
  { key: 'delete', title: 'Delete', icon: 'mdi-delete', color: 'error', onClick: () => { submodelToDelete.value = item; } },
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

const addSubmodels = () => {
  if (file.value == undefined) {
    return
  }
  ResourceManagementClient.submodelsApi.addSubmodels(props.resourceId, file.value).then(() => {
    file.value = undefined
    loadData()
  }).catch((e) => {
    console.log(e)
  })
}

onMounted(() => {
  loadData()
})
</script>