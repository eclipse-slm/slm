<template>
  <base-material-card
    :title="$t('catalog.wizard.archiveTitle')"
    class="slm-narrow"
  >
    <v-file-input
      v-model="file"
      accept=".tar.gz,.tgz,.zip"
      prepend-icon=""
      prepend-inner-icon="mdi-paperclip"
      :label="$t('catalog.wizard.archiveFile')"
      :hint="stored ? $t('catalog.wizard.fileKept') : undefined"
      :persistent-hint="stored"
      :error-messages="missing ? $t('catalog.wizard.fileMissing') : []"
      @update:model-value="onFileSelected"
    />
    <template v-if="stored">
      <v-btn
        class="mt-3"
        prepend-icon="mdi-download"
        @click="onDownloadClicked"
      >
        {{ fileName }}
      </v-btn>
      <p
        v-if="localVersion.deploymentDefinition.sha256"
        class="text-muted mono mt-3 mb-0"
      >
        SHA-256: {{ localVersion.deploymentDefinition.sha256 }}
      </p>
    </template>
  </base-material-card>

  <wizard-actions
    class="slm-narrow"
    :back="$t('buttons.Back')"
    :next="$t('catalog.next')"
    @back="$emit('step-canceled', stepNumber)"
    @next="onNextButtonClicked"
  />
</template>

<script>
import axios from 'axios'
import serviceOfferingVersionStepMixin
  from '@/components/service_offerings/wizard_service_offering_version/serviceOfferingVersionStepMixin'
import WizardActions from "@/components/service_offerings/wizard/WizardActions.vue";
import logRequestError from "@/api/restApiHelper";
import {downloadBlob} from "@/components/service_offerings/download";

export default {
  name: 'ServiceOfferingVersionWizardStep2DeploymentDefinitionFileArchive',
  components: {WizardActions},
  mixins: [serviceOfferingVersionStepMixin],
  props: {
    editMode: {
      type: Boolean,
      default: false
    },
    serviceOfferingVersion: {
      type: Object,
      default: null
    },
    serviceVendorId: {
      type: String,
      default: null
    },
  },
  emits: ['step-canceled', 'step-completed', 'update:serviceOfferingVersion'],
  data () {
    const {uploadFile} = this.serviceOfferingVersion?.deploymentDefinition ?? {}
    return {
      stepNumber: 2,
      // Chosen before going to a later step and back
      file: uploadFile instanceof File ? uploadFile : null,
      missing: false,
    }
  },
  computed: {
    /** The version has a file already, a new one replaces it */
    stored () {
      return Boolean(this.localVersion.deploymentDefinition.archivePath)
    },
    fileName () {
      return this.localVersion.deploymentDefinition.archiveFilename || 'archive'
    },
  },
  methods: {
    onFileSelected (file) {
      this.localVersion.deploymentDefinition.uploadFile = file ?? ''
      this.missing = false
    },
    onNextButtonClicked () {
      if (!this.file && !this.stored) {
        this.missing = true
        return
      }
      this.emitVersionUpdate()
      this.$emit('step-completed', this.stepNumber)
    },
    async onDownloadClicked () {
      const {serviceOfferingId, id} = this.localVersion
      try {
        const {data} = await axios.get(
          `/service-management/services/offerings/${serviceOfferingId}/versions/${id}/file/${this.fileName}`,
          {responseType: 'blob'})
        downloadBlob(data, this.fileName)
      } catch (error) {
        this.$toast.error(this.$t('catalog.wizard.downloadFailed'))
        logRequestError(error)
      }
    },
  },
}
</script>
