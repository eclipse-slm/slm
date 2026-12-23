<template>
  <ValidationForm
    v-slot="{ handleSubmit }"
    @submit="() => {}"
  >
    <base-material-card :title="$t('catalog.wizard.container')">
      <docker-container-image-name v-model:new-service-offering="localVersion" />
      <div class="slm-field-row">
        <docker-container-restart-policy v-model:new-service-offering="localVersion" />
        <service-repository-select
          v-model="localVersion.serviceRepositories"
          :service-vendor-id="serviceVendorId"
        />
      </div>
      <p class="text-muted mb-0 mt-2">
        {{ $t('catalog.wizard.serviceOptionHint') }}
      </p>
      <docker-container-port-mapping
        v-model:port-mappings="localVersion.deploymentDefinition.portMappings"
        editable
      />
      <docker-container-volume-mapping
        v-model:volumes="localVersion.deploymentDefinition.volumes"
        editable
      />
      <docker-container-environment-variables
        v-model:environment-variables="localVersion.deploymentDefinition.environmentVariables"
        editable
        addable
      />
      <docker-container-labels
        v-model:labels="localVersion.deploymentDefinition.labels"
        editable
      />
    </base-material-card>

    <wizard-actions
      :back="$t('buttons.Back')"
      :next="$t('catalog.next')"
      @back="onCancelButtonClicked"
      @next="handleSubmit(onNextButtonClicked)"
    />
  </ValidationForm>
</template>

<script>
import serviceOfferingVersionStepMixin
  from '@/components/service_offerings/wizard_service_offering_version/serviceOfferingVersionStepMixin'
import DockerContainerEnvironmentVariables from './Docker/DockerEnvironmentVariables'
import {
  createDockerContainerServiceOptions,
  reconcileDockerContainerServiceOptions,
  snapshotDockerContainerEntries,
  toWizardDockerContainerDeploymentDefinition
} from '@/components/service_offerings/wizard_service_offering_version/serviceOfferingVersionWizard'
import DockerContainerRestartPolicy
  from '@/components/service_offerings/wizard_service_offering_version/Docker/DockerContainerRestartPolicy'
import DockerContainerLabels
  from '@/components/service_offerings/wizard_service_offering_version/Docker/DockerContainerLabels'
import DockerContainerVolumeMapping
  from '@/components/service_offerings/wizard_service_offering_version/Docker/DockerContainerVolumes'
import DockerContainerPortMapping
  from '@/components/service_offerings/wizard_service_offering_version/Docker/DockerContainerPortMappings'
import DockerContainerImageName
  from '@/components/service_offerings/wizard_service_offering_version/Docker/DockerContainerImageName'
import ServiceRepositorySelect
  from '@/components/service_offerings/wizard_service_offering_version/ServiceRepositorySelect'
import WizardActions from "@/components/service_offerings/wizard/WizardActions.vue";
import {Form as ValidationForm} from "vee-validate";

export default {
    name: 'ServiceOfferingVersionWizardStep2DeploymentDefinitionDockerContainer',
    components: {
      DockerContainerRestartPolicy,
      DockerContainerLabels,
      DockerContainerVolumeMapping,
      DockerContainerPortMapping,
      DockerContainerImageName,
      DockerContainerEnvironmentVariables,
      ServiceRepositorySelect,
      ValidationForm,
      WizardActions
    },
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
      }
    },

    created () {
      if (this.editMode) {
        // Mark the entries that have a service option
        this.localVersion.deploymentDefinition = toWizardDockerContainerDeploymentDefinition(
          this.localVersion.deploymentDefinition, this.localVersion.serviceOptionCategories)
      }
      // Entries of the deployment definition as loaded, to detect entries removed or changed in this step
      this.initialEntries = this.editMode ? snapshotDockerContainerEntries(this.localVersion.deploymentDefinition) : {}
    },

    methods: {
      onCancelButtonClicked () {
        this.$emit('step-canceled', this.stepNumber)
      },
      async onNextButtonClicked () {
        if (this.editMode) {
          // Keep the service options of the loaded version, only add / remove / update the options of entries that
          // were added / removed / changed / (un)marked in this step
          this.localVersion.serviceOptionCategories = reconcileDockerContainerServiceOptions(
            this.localVersion.deploymentDefinition, this.localVersion.serviceOptionCategories, this.initialEntries)
        } else {
          // Only entries marked as service option become service options, the others are fixed configuration
          this.localVersion.serviceOptionCategories = createDockerContainerServiceOptions(
            this.localVersion.deploymentDefinition)
        }

        this.emitVersionUpdate()

        this.$emit('step-completed', this.stepNumber)
      },
    },

  }
</script>
