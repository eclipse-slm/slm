<template>
  <v-container
    fluid
  >
    <ValidationForm
      ref="observer"
      v-slot="{ meta, handleSubmit, validate }"
    >
      <v-list :opened="['Container', 'Environment']">
        <v-list-group value="Container">
          <template #activator="{props}">
            <v-list-item
              v-bind="props"
              title="Container"
            />
          </template>

          <div v-if="config_Container">
            <docker-container-image-name
              v-model:new-service-offering="localVersion"
            />

            <service-repository-select
              v-model="localVersion.serviceRepositories"
              label="Docker Registry Credentials"
              :service-vendor-id="serviceVendorId"
              :multiple="false"
            />

            <docker-container-restart-policy
              v-model:new-service-offering="localVersion"
            />

            <docker-container-port-mapping
              v-model:port-mappings="localVersion.deploymentDefinition.portMappings"
              :editable="true"
            />

            <docker-container-volume-mapping
              v-model:volumes="localVersion.deploymentDefinition.volumes"
              :editable="true"
            />

            <docker-container-labels
              v-model:labels="localVersion.deploymentDefinition.labels"
              :editable="true"
            />
          </div>
        </v-list-group>

        <v-list-group value="Environment">
          <template #activator="{props}">
            <v-list-item
              v-bind="props"
              title="Environment"
            />
          </template>

          <docker-container-environment-variables
            v-if="config_Environment"
            v-model:environment-variables="localVersion.deploymentDefinition.environmentVariables"
            :editable="true"
            :addable="true"
          />
        </v-list-group>
        <v-row>
          <v-col />
        </v-row>
      </v-list>
      <!-- Navigation Buttons-->
      <v-card-actions>
        <v-btn
          variant="elevated"
          :color="$vuetify.theme.themes.light.colors.secondary"
          type="submit"
          @click="onCancelButtonClicked()"
        >
          {{ $t('buttons.Back') }}
        </v-btn>
        <v-spacer />
        <v-btn
          variant="elevated"
          :color="!meta.valid ? $vuetify.theme.themes.light.colors.disable : $vuetify.theme.themes.light.colors.secondary"
          @click="!meta.valid ? validate() : handleSubmit(onNextButtonClicked)"
        >
          {{ $t('buttons.Next') }}
        </v-btn>
      </v-card-actions>
    </ValidationForm>
  </v-container>
</template>

<script>
import serviceOfferingVersionStepMixin
  from '@/components/service_offerings/wizard_service_offering_version/serviceOfferingVersionStepMixin'
import DockerContainerEnvironmentVariables from './Docker/DockerEnvironmentVariables'
import {deleteServiceOption, isEnvVarExisting, isServiceOptionExisting} from '@/utils/serviceOptionUtil'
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
      ValidationForm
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
        config_Container: true,
        config_Environment: true,
      }
    },

    created () {
    },

    methods: {
      onCancelButtonClicked () {
        this.$emit('step-canceled', this.stepNumber)
      },
      async onNextButtonClicked () {
        if (this.editMode) {
          // Check for Service Options without related Environment Variable
          for (const serviceOptionCategory of this.localVersion.serviceOptionCategories) {
            for (const serviceOption of serviceOptionCategory.serviceOptions) {
              // Remove Service Option without Environment Variable
              if (!isEnvVarExisting(serviceOption.key, this.localVersion.deploymentDefinition.environmentVariables)) {
                this.localVersion.serviceOptionCategories = deleteServiceOption(serviceOption.key, this.localVersion.serviceOptionCategories)
              }
            }
          }
          // Check for Environment Variables for Service Options
          for (const envVar of this.localVersion.deploymentDefinition.environmentVariables) {
            if (isServiceOptionExisting(envVar.key, this.localVersion.serviceOptionCategories)) {
              // Remove Service Option if it is disabled for this Environment Variable
              if (!envVar.serviceOption) {
                this.localVersion.serviceOptionCategories = deleteServiceOption(envVar.key, this.localVersion.serviceOptionCategories)
              }
            } else {
              // Add Service Option if it is enabled for this Environment Variable
              if (envVar.serviceOption) {
                this.localVersion.serviceOptionCategories[0].serviceOptions.push({
                  key: envVar.key,
                  relation: '',
                  name: envVar.key,
                  description: '',
                  optionType: 'ENVIRONMENT_VARIABLE',
                  defaultValue: envVar.value,
                  valueType: 'STRING',
                  valueOptions: [],
                  required: false,
                  editable: false,
                })
              }
            }
          }
        } else {
          this.localVersion.serviceOptionCategories = []

          if (this.localVersion.deploymentDefinition.environmentVariables.length > 0) {
            const envVarServiceOptions = []
            for (const envVar of this.localVersion.deploymentDefinition.environmentVariables) {
              envVarServiceOptions.push({
                key: envVar.key,
                relation: '',
                name: envVar.key,
                description: '',
                defaultValue: envVar.value,
                optionType: 'ENVIRONMENT_VARIABLE',
                valueType: 'STRING',
                valueOptions: [],
                required: false,
                editable: false,
              })
            }

            this.localVersion.serviceOptionCategories.push({
              id: this.localVersion.serviceOptionCategories.length + 1,
              name: 'Environment',
              serviceOptions: envVarServiceOptions,
            })
          }

          if (this.localVersion.deploymentDefinition.labels.length > 0) {
            const labelServiceOptions = []
            for (const label of this.localVersion.deploymentDefinition.labels) {
              labelServiceOptions.push({
                key: label.name,
                relation: '',
                name: label.name,
                description: '',
                defaultValue: label.value,
                optionType: 'LABEL',
                valueType: 'STRING',
                valueOptions: [],
                required: false,
                editable: false,
              })
            }

            this.localVersion.serviceOptionCategories.push({
              id: this.localVersion.serviceOptionCategories.length + 1,
              name: 'Labels',
              serviceOptions: labelServiceOptions,
            })
          }

          if (this.localVersion.deploymentDefinition.volumes.length > 0) {
            const volumeServiceOptions = []
            for (const volume of this.localVersion.deploymentDefinition.volumes) {
              volumeServiceOptions.push({
                key: volume.containerPath,
                relation: '',
                name: volume.name,
                description: '',
                defaultValue: volume.name,
                optionType: 'VOLUME',
                valueType: 'VOLUME',
                valueOptions: [],
                required: false,
                editable: false,
              })
            }

            this.localVersion.serviceOptionCategories.push({
              id: this.localVersion.serviceOptionCategories.length + 1,
              name: 'Volumes',
              serviceOptions: volumeServiceOptions,
            })
          }

          if (this.localVersion.deploymentDefinition.portMappings.length > 0) {
            const portMappingServiceOptions = []
            for (const portMapping of this.localVersion.deploymentDefinition.portMappings) {
              portMappingServiceOptions.push({
                key: portMapping.containerPort,
                relation: '',
                name: portMapping.containerPort,
                description: '',
                defaultValue: portMapping.hostPort,
                optionType: 'PORT_MAPPING',
                valueType: 'PORT',
                valueOptions: [],
                required: false,
                editable: false,
              })
            }

            this.localVersion.serviceOptionCategories.push({
              id: this.localVersion.serviceOptionCategories.length + 1,
              name: 'Port Mappings',
              serviceOptions: portMappingServiceOptions,
            })
          }
        }

        this.emitVersionUpdate()

        this.$emit('step-completed', this.stepNumber)
      },
    },

  }
</script>
