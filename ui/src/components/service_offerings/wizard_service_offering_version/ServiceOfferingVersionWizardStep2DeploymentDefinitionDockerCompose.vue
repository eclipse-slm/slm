<template>
  <base-material-card :title="$t('catalog.wizard.composeTitle')">
    <v-file-input
      v-model="uploadedComposeFile"
      accept=".yml,.yaml"
      prepend-icon=""
      prepend-inner-icon="mdi-paperclip"
      :label="$t('catalog.wizard.composeFile')"
      :error-messages="error"
      @update:model-value="onComposeFileSelected"
    />
    <template v-if="definition.composeFile">
      <v-textarea
        class="slm-code mt-2"
        :label="$t('catalog.wizard.content')"
        :model-value="definition.composeFile"
        rows="6"
        auto-grow
        max-rows="20"
        readonly
      />
      <docker-environment-variables
        v-if="definition.environmentVariables?.length"
        v-model:environment-variables="definition.environmentVariables"
      />
    </template>
    <service-repository-select
      v-model="localVersion.serviceRepositories"
      class="mt-6"
      :service-vendor-id="serviceVendorId"
      multiple
    />
  </base-material-card>

  <template v-if="definition.composeFile">
    <base-material-card
      v-for="file in envFiles"
      :key="file.name ?? '.env'"
      :title="file.name ?? $t('catalog.wizard.dotEnvTitle')"
      class="mt-5"
    >
      <v-file-input
        :accept="file.name"
        prepend-icon=""
        prepend-inner-icon="mdi-paperclip"
        :label="$t('catalog.wizard.selectFile', {name: file.name ?? '.env'})"
        hide-details="auto"
        @update:model-value="onEnvFileSelected($event, file.name)"
      />
      <template v-if="file.value.content">
        <v-textarea
          class="slm-code mt-4"
          :label="$t('catalog.wizard.content')"
          :model-value="file.value.content"
          rows="3"
          auto-grow
          max-rows="12"
          hide-details
          readonly
        />
        <docker-environment-variables
          v-if="file.value.environmentVariables.length > 0"
          v-model:environment-variables="file.value.environmentVariables"
        />
      </template>
    </base-material-card>
  </template>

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
import {
  parseComposeFile,
  parseEnvFileContent,
  reconcileComposeServiceOptions,
  toWizardComposeDeploymentDefinition
} from '@/components/service_offerings/wizard_service_offering_version/serviceOfferingVersionWizard'
import ServiceRepositorySelect
  from '@/components/service_offerings/wizard_service_offering_version/ServiceRepositorySelect.vue'
import WizardActions from "@/components/service_offerings/wizard/WizardActions.vue";

export default {
  name: 'ServiceOfferingVersionWizardStep2DeploymentDefinitionDockerCompose',
  components: {DockerEnvironmentVariables, ServiceRepositorySelect, WizardActions},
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
      uploadedComposeFile: null,
      error: [],
    }
  },
  computed: {
    definition () {
      return this.localVersion.deploymentDefinition
    },
    /** The .env file (without name) and the env files named in the compose file */
    envFiles () {
      return [
        { value: this.definition.dotEnvFile },
        ...Object.entries(this.definition.envFiles ?? {}).map(([name, value]) => ({ name, value })),
      ]
    },
  },
  created () {
    if (this.editMode) {
      // The API returns the .env file and the env files as content strings: parse them and the compose file and mark
      // the variables that have a service option
      this.localVersion.deploymentDefinition = toWizardComposeDeploymentDefinition(
        this.localVersion.deploymentDefinition, this.localVersion.serviceOptionCategories)
    }
  },
  methods: {
    onNextButtonClicked () {
      if (!this.definition.composeFile) {
        this.error = [this.$t('catalog.wizard.fileMissing')]
      }
      if (this.error.length > 0) {
        return
      }
      this.localVersion.serviceOptionCategories = reconcileComposeServiceOptions(
        this.localVersion.deploymentDefinition, this.localVersion.serviceOptionCategories)
      this.emitVersionUpdate()
      this.$emit('step-completed', this.stepNumber)
    },
    async onComposeFileSelected (file) {
      this.error = []
      if (!file) {
        return
      }
      const content = await file.text()
      try {
        const { environmentVariables, envFileNames } = parseComposeFile(content)
        this.definition.composeFile = content
        this.definition.environmentVariables = environmentVariables
        this.definition.envFiles = Object.fromEntries(envFileNames.map(fileName =>
          [fileName, { fileName, content: '', environmentVariables: [] }]))
      } catch (e) {
        console.error(e)
        this.error = [this.$t('catalog.wizard.unreadable')]
      }
    },
    async onEnvFileSelected (file, name) {
      if (!file) {
        return
      }
      const content = await file.text()
      const target = name === undefined ? this.definition.dotEnvFile : this.definition.envFiles[name]
      target.content = content
      target.environmentVariables = parseEnvFileContent(content)
    },
  },
}
</script>
