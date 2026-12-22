<template>
  <base-material-card :title="$t('catalog.wizard.manifestTitle')">
    <v-file-input
      v-model="uploadedManifestFile"
      accept=".yml,.yaml"
      prepend-icon=""
      prepend-inner-icon="mdi-paperclip"
      :label="$t('catalog.wizard.manifestFile')"
      class="mb-2"
      @update:model-value="onManifestFileSelected"
    />
    <v-textarea
      v-model="localVersion.deploymentDefinition.manifestFile"
      class="slm-code"
      :label="$t('catalog.wizard.content')"
      rows="8"
      auto-grow
      max-rows="24"
      :error-messages="error"
      @change="parse(true)"
    />

    <docker-environment-variables
      v-if="localVersion.deploymentDefinition.environmentVariables?.length"
      v-model:environment-variables="localVersion.deploymentDefinition.environmentVariables"
    />
    <docker-environment-variables
      v-if="localVersion.deploymentDefinition.stringReplacements?.length"
      v-model:environment-variables="localVersion.deploymentDefinition.stringReplacements"
      :subheader="$t('catalog.wizard.placeholders')"
    />
    <service-repository-select
      v-model="localVersion.serviceRepositories"
      class="mt-6"
      :service-vendor-id="serviceVendorId"
      multiple
    />
  </base-material-card>

  <wizard-actions
    :back="$t('buttons.Back')"
    :next="$t('catalog.next')"
    @back="$emit('step-canceled', stepNumber)"
    @next="onNextButtonClicked"
  />
</template>

<script>
import serviceOfferingVersionStepMixin
  from '@/components/service_offerings/wizard_service_offering_version/serviceOfferingVersionStepMixin'
import DockerEnvironmentVariables
  from '@/components/service_offerings/wizard_service_offering_version/Docker/DockerEnvironmentVariables.vue'
import ServiceRepositorySelect
  from "@/components/service_offerings/wizard_service_offering_version/ServiceRepositorySelect.vue";
import WizardActions from "@/components/service_offerings/wizard/WizardActions.vue";
import {kubernetesServiceOptions, markOptions, parseManifest} from "./kubernetesManifest";

export default {
  name: 'ServiceOfferingVersionWizardStep2DeploymentDefinitionKubernetes',
  components: {ServiceRepositorySelect, DockerEnvironmentVariables, WizardActions},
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
    return {
      stepNumber: 2,
      uploadedManifestFile: null,
      error: [],
    }
  },
  created () {
    if (this.localVersion.deploymentDefinition.manifestFile) {
      this.parse(false)
    }
  },
  methods: {
    /** Lists the variables of the manifest; `keepMarks` for a manifest changed in this step */
    parse (keepMarks) {
      const definition = this.localVersion.deploymentDefinition
      const options = keepMarks
        ? kubernetesServiceOptions(definition, this.localVersion.serviceOptionCategories)
        : this.localVersion.serviceOptionCategories
      try {
        const {environmentVariables, stringReplacements} = parseManifest(definition.manifestFile)
        definition.environmentVariables = markOptions(environmentVariables, options, 'ENVIRONMENT_VARIABLE')
        definition.stringReplacements = markOptions(stringReplacements, options, 'STRING_REPLACE')
        this.error = []
      } catch (e) {
        console.error(e)
        this.error = [this.$t('catalog.wizard.unreadable')]
      }
    },
    async onManifestFileSelected (file) {
      if (file) {
        this.localVersion.deploymentDefinition.manifestFile = await file.text()
        this.parse(true)
      }
    },
    onNextButtonClicked () {
      if (!this.localVersion.deploymentDefinition.manifestFile) {
        this.error = [this.$t('catalog.wizard.fileMissing')]
      }
      if (this.error.length > 0) {
        return
      }
      this.localVersion.serviceOptionCategories = kubernetesServiceOptions(
        this.localVersion.deploymentDefinition, this.localVersion.serviceOptionCategories)
      this.emitVersionUpdate()
      this.$emit('step-completed', this.stepNumber)
    },
  },
}
</script>
