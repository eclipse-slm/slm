<template>
  <v-container>
    <base-material-card
      flat
      width="100%"
      color="secondary"
    >
      <template #heading>
        {{ $t('BillOfMaterials.Title') }}
      </template>
      <v-card-text>
        <v-row
          align="center"
          dense
        >
          <v-col
            cols="12"
            md="6"
          >
            <v-file-input
              v-model="uploadFile"
              accept=".json,application/json,application/vnd.cyclonedx+json"
              :label="$t('BillOfMaterials.File')"
              density="compact"
              variant="outlined"
              hide-details
              :disabled="!serviceOfferingVersionId"
            />
          </v-col>
          <v-col
            cols="12"
            md="6"
          >
            <v-btn
              class="ma-1"
              color="secondary"
              prepend-icon="mdi-upload"
              :disabled="!uploadFile || !serviceOfferingVersionId"
              @click="onUploadClicked"
            >
              {{ $t('BillOfMaterials.Upload') }}
            </v-btn>
            <v-btn
              class="ma-1"
              color="info"
              prepend-icon="mdi-download"
              :disabled="bom == null"
              @click="onDownloadClicked"
            >
              {{ $t('BillOfMaterials.Download') }}
            </v-btn>
            <v-btn
              class="ma-1"
              color="error"
              prepend-icon="mdi-delete"
              :disabled="bom == null"
              @click="onRemoveClicked"
            >
              {{ $t('BillOfMaterials.Remove') }}
            </v-btn>
          </v-col>
        </v-row>

        <div
          v-if="summary == null"
          class="mt-4"
        >
          {{ $t('BillOfMaterials.None') }}
        </div>
        <div v-else>
          <div class="mt-4 mb-2">
            {{ $t('BillOfMaterials.Format') }}: CycloneDX {{ summary.specVersion }}
            <span v-if="summary.subjectName">
              | {{ $t('BillOfMaterials.Subject') }}: {{ summary.subjectName }} {{ summary.subjectVersion }}
            </span>
          </div>
          <v-data-table
            :items="summary.components"
            :headers="headers"
            density="compact"
          >
            <template #item.licenses="{ item }">
              {{ item.licenses.join(', ') }}
            </template>
            <template #item.modelCard="{ item }">
              <div v-if="item.modelCard">
                <div v-if="item.modelCard.task">
                  {{ $t('BillOfMaterials.Task') }}: {{ item.modelCard.task }}
                </div>
                <div v-if="item.modelCard.architectureFamily">
                  {{ $t('BillOfMaterials.ArchitectureFamily') }}: {{ item.modelCard.architectureFamily }}
                </div>
                <div v-if="item.modelCard.quantization">
                  {{ $t('BillOfMaterials.Quantization') }}: {{ item.modelCard.quantization }}
                </div>
                <div v-if="item.modelCard.datasets.length > 0">
                  {{ $t('BillOfMaterials.Datasets') }}: {{ item.modelCard.datasets.join(', ') }}
                </div>
              </div>
            </template>
          </v-data-table>
        </div>
      </v-card-text>
    </base-material-card>
  </v-container>
</template>

<script>
import ServiceManagementClient from "@/api/service-management/service-management-client";
import logRequestError from "@/api/restApiHelper";
import {summarizeBom} from "@/components/service_offerings/bill_of_materials/billOfMaterials";

export default {
  name: 'ServiceOfferingDetailsBillOfMaterials',
  props: {
    serviceOffering: { type: Object, default: null },
    serviceOfferingVersionId: { type: String, default: null }
  },
  data () {
    return {
      bom: null,
      uploadFile: null,
    }
  },
  computed: {
    summary () {
      if (this.bom == null) {
        return null
      }
      try {
        return summarizeBom(this.bom)
      } catch (e) {
        console.log(e)
        return null
      }
    },
    headers () {
      return [
        { title: this.$t('BillOfMaterials.Name'), key: 'name' },
        { title: this.$t('BillOfMaterials.Version'), key: 'version' },
        { title: this.$t('BillOfMaterials.Type'), key: 'type' },
        { title: this.$t('BillOfMaterials.Licenses'), key: 'licenses', sortable: false },
        { title: this.$t('BillOfMaterials.ModelCard'), key: 'modelCard', sortable: false },
      ]
    },
  },
  watch: {
    serviceOfferingVersionId () {
      this.loadBom()
    }
  },
  mounted () {
    this.loadBom()
  },
  methods: {
    api () {
      return ServiceManagementClient.serviceOfferingVersionsApi
    },
    loadBom () {
      this.bom = null
      if (!this.serviceOfferingVersionId) {
        return
      }
      this.api().getServiceOfferingVersionById(this.serviceOffering.id, this.serviceOfferingVersionId)
        .then(response => {
          if (!response.data.hasBillOfMaterials) {
            return
          }
          return this.api().getServiceOfferingVersionBillOfMaterials(this.serviceOffering.id, this.serviceOfferingVersionId)
            .then(bomResponse => {
              this.bom = bomResponse.data
            })
        }).catch(logRequestError)
    },
    async onUploadClicked () {
      const file = Array.isArray(this.uploadFile) ? this.uploadFile[0] : this.uploadFile
      if (!file) {
        return
      }
      try {
        const content = await file.text()
        await this.api().setServiceOfferingVersionBillOfMaterials(this.serviceOffering.id, this.serviceOfferingVersionId, content)
        this.$toast.info(this.$t('BillOfMaterials.Uploaded'))
        this.uploadFile = null
        this.loadBom()
      } catch (error) {
        this.$toast.error(this.$t('BillOfMaterials.UploadFailed') + ': ' + (error?.response?.data?.message ?? error))
      }
    },
    onDownloadClicked () {
      const content = typeof this.bom === 'string' ? this.bom : JSON.stringify(this.bom, null, 2)
      const url = URL.createObjectURL(new Blob([content], { type: 'application/vnd.cyclonedx+json' }))
      const link = document.createElement('a')
      link.href = url
      link.download = `bom-${this.serviceOfferingVersionId}.cdx.json`
      link.click()
      URL.revokeObjectURL(url)
    },
    onRemoveClicked () {
      this.api().deleteServiceOfferingVersionBillOfMaterials(this.serviceOffering.id, this.serviceOfferingVersionId)
        .then(() => {
          this.$toast.info(this.$t('BillOfMaterials.Removed'))
          this.loadBom()
        }).catch(logRequestError)
    },
  }
}
</script>
