<template>
  <base-material-card :title="$t('BillOfMaterials.Title')">
    <template #after-heading>
      <template v-if="bom != null">
        <v-btn
          prepend-icon="mdi-download"
          @click="onDownloadClicked"
        >
          {{ $t('BillOfMaterials.Download') }}
        </v-btn>
        <v-btn
          color="error"
          variant="text"
          prepend-icon="mdi-delete-outline"
          @click="onRemoveClicked"
        >
          {{ $t('BillOfMaterials.Remove') }}
        </v-btn>
      </template>
    </template>

    <div class="d-flex flex-wrap align-center ga-3 mb-4">
      <v-file-input
        v-model="uploadFile"
        accept=".json,application/json,application/vnd.cyclonedx+json"
        prepend-icon=""
        prepend-inner-icon="mdi-paperclip"
        :label="$t('BillOfMaterials.File')"
        class="slm-bom-file"
        hide-details
        :disabled="!serviceOfferingVersionId"
      />
      <v-btn
        prepend-icon="mdi-upload"
        :color="uploadFile ? 'primary' : undefined"
        :disabled="!uploadFile || !serviceOfferingVersionId"
        @click="onUploadClicked"
      >
        {{ $t('BillOfMaterials.Upload') }}
      </v-btn>
    </div>

    <p
      v-if="summary == null"
      class="text-muted mb-0"
    >
      {{ $t('BillOfMaterials.None') }}
    </p>
    <template v-else>
      <p class="text-muted">
        CycloneDX {{ summary.specVersion }}
        <template v-if="summary.subjectName">
          · {{ $t('BillOfMaterials.Subject') }} {{ summary.subjectName }} {{ summary.subjectVersion }}
        </template>
      </p>
      <v-data-table
        :items="summary.components"
        :headers="headers"
        :hide-default-footer="summary.components.length <= 10"
      >
        <template #item.licenses="{ item }">
          {{ item.licenses.join(', ') }}
        </template>
        <template #item.modelCard="{ item }">
          <template v-if="item.modelCard">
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
          </template>
        </template>
      </v-data-table>
    </template>
  </base-material-card>
</template>

<script>
import ServiceManagementClient from "@/api/service-management/service-management-client";
import {downloadBlob} from "@/components/service_offerings/download";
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
      downloadBlob(content, `bom-${this.serviceOfferingVersionId}.cdx.json`, 'application/vnd.cyclonedx+json')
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

<style lang="scss">
.slm-bom-file { flex: 1 1 240px; max-width: 420px; }
</style>
