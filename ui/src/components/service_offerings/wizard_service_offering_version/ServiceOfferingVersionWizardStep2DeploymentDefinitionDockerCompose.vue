<template>
  <v-container
    fluid
  >
    <v-list
      :opened="['Compose File', '.env File (Optional)', 'Environment']"
    >
      <!-- Docker Compose File !-->
      <v-list-group value="Compose File">
        <template #activator="{props}">
          <v-list-item
            v-bind="props"
            title="Compose File"
          />
        </template>
        <div class="ma-4">
          <v-row>
            <v-col>
              <v-file-input
                v-model="uploadedComposeFile"
                accept=".yml,.yaml"
                label="Click here to select Docker Compose file"
                auto-grow
                density="compact"
                variant="outlined"
                @update:model-value="onLoadComposeFileClicked"
              />
            </v-col>
            <v-spacer />
          </v-row>
          <v-textarea
            v-model="localVersion.deploymentDefinition.composeFile"
            class="full-width"
            variant="outlined"
            density="compact"
            :readonly="true"
          />
        </div>
      </v-list-group>

      <!-- .env File !-->
      <v-list-group
        v-if="uploadedComposeFile || (editMode && localVersion.deploymentDefinition.composeFile)"
        value=".env File (Optional)"
      >
        <template #activator="{props}">
          <v-list-item
            v-bind="props"
            title=".env File (Optional)"
          />
        </template>
        <div class="ma-4">
          <v-row>
            <v-col>
              <v-file-input
                v-model="uploadedDotEnvFile"
                label="Click here to select .env file"
                variant="outlined"
                density="compact"
                @update:model-value="onLoadDotEnvFileClicked"
              />
            </v-col>
            <v-spacer />
          </v-row>

          <v-textarea
            v-model="localVersion.deploymentDefinition.dotEnvFile.content"
            class="full-width"
            variant="outlined"
            density="compact"
            :readonly="true"
          />
          <docker-container-environment-variables
            v-if="localVersion.deploymentDefinition.dotEnvFile.environmentVariables.length > 0"
            v-model:environment-variables="localVersion.deploymentDefinition.dotEnvFile.environmentVariables"
          />
        </div>
      </v-list-group>
      <!-- Environment Variable Files !-->
      <v-list-group
        v-if="envFilesDefined"
        value="Environment Variable Files"
      >
        <template #activator="{props}">
          <v-list-item
            v-bind="props"
            title="Environment Variable Files"
          />
        </template>
        <v-list>
          <v-list-group
            v-for="environmentVariableFile in localVersion.deploymentDefinition.envFiles"
            :key="environmentVariableFile.fileName"
            :value="environmentVariableFile.fileName"
          >
            <template #activator="{props}">
              <v-list-item
                class="mx-8"
                v-bind="props"
                :title="environmentVariableFile.fileName"
              />
            </template>
            <div class="ma-4">
              <v-row>
                <v-col>
                  <v-file-input
                    v-model="uploadedEnvFiles[environmentVariableFile.fileName]"
                    :accept="environmentVariableFile.fileName"
                    :label="'Click here to select ' + environmentVariableFile.fileName"
                    density="compact"
                    variant="outlined"
                    @update:model-value="onLoadEnvFileClicked(environmentVariableFile.fileName)"
                  />
                </v-col>
              </v-row>
              <v-textarea
                v-model="environmentVariableFile.content"
                class="full-width mx-4"
                variant="outlined"
                auto-grow
                :readonly="true"
              />
              <docker-container-environment-variables
                v-model:environment-variables="environmentVariableFile.environmentVariables"
              />
            </div>
          </v-list-group>
        </v-list>
      </v-list-group>

      <!-- Environment Variables !-->
      <v-list-group
        v-if="envVarsDefined"
        value="Environment"
      >
        <template #activator="{props}">
          <v-list-item
            v-bind="props"
            title="Environment"
          />
        </template>
        <docker-container-environment-variables
          v-model:environment-variables="localVersion.deploymentDefinition.environmentVariables"
          :addable="false"
        />
      </v-list-group>
    </v-list>

    <service-repository-select
      v-model="localVersion.serviceRepositories"
      label="Docker Registries Credentials"
      :service-vendor-id="serviceVendorId"
      :multiple="true"
      class="ma-2"
    />

    <!-- Navigation Buttons-->
    <v-card-actions>
      <v-btn
        variant="elevated"
        :color="$vuetify.theme.themes.light.colors.secondary"
        @click="onCancelButtonClicked()"
      >
        {{ $t('buttons.Back') }}
      </v-btn>
      <v-spacer />
      <v-btn
        variant="elevated"
        :color="$vuetify.theme.themes.light.colors.secondary"
        @click="onNextButtonClicked()"
      >
        {{ $t('buttons.Next') }}
      </v-btn>
    </v-card-actions>
  </v-container>
</template>

<script>
import serviceOfferingVersionStepMixin
  from '@/components/service_offerings/wizard_service_offering_version/serviceOfferingVersionStepMixin'
import DockerContainerEnvironmentVariables
  from '@/components/service_offerings/wizard_service_offering_version/Docker/DockerEnvironmentVariables'
import 'vue-json-pretty/lib/styles.css'
import {
  parseComposeFile,
  parseEnvFileContent,
  reconcileComposeServiceOptions,
  toWizardComposeDeploymentDefinition
} from '@/components/service_offerings/wizard_service_offering_version/serviceOfferingVersionWizard'
import ServiceRepositorySelect
  from '@/components/service_offerings/wizard_service_offering_version/ServiceRepositorySelect'

  export default {
    name: 'ServiceOfferingVersionWizardStep2DeploymentDefinitionDockerCompose',
    components: {
      DockerContainerEnvironmentVariables,
      ServiceRepositorySelect,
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
        validForm: false,
        uploadedComposeFile: null,
        uploadedDotEnvFile: null,
        uploadedEnvFiles: [],
        envVarsDefined: false,
        envFilesDefined: false,
      }
    },
    created () {
      if (this.editMode) {
        // The API returns the .env file and the env files as content strings: parse them and the compose file and mark
        // the variables that have a service option
        this.localVersion.deploymentDefinition = toWizardComposeDeploymentDefinition(
          this.localVersion.deploymentDefinition, this.localVersion.serviceOptionCategories)
        this.updateDefinedSections()
      }
    },
    methods: {
      onCancelButtonClicked () {
        this.$emit('step-canceled', this.stepNumber)
      },
      onNextButtonClicked () {
        this.localVersion.serviceOptionCategories = reconcileComposeServiceOptions(
          this.localVersion.deploymentDefinition, this.localVersion.serviceOptionCategories)

        this.emitVersionUpdate()

        this.$emit('step-completed', this.stepNumber)
      },
      parseComposeFile (composeFileContent) {
        const { environmentVariables, envFileNames } = parseComposeFile(composeFileContent)
        this.localVersion.deploymentDefinition.environmentVariables = environmentVariables
        this.localVersion.deploymentDefinition.envFiles = {}
        for (const envFileName of envFileNames) {
          this.localVersion.deploymentDefinition.envFiles[envFileName] = {
            fileName: envFileName,
            content: '',
            environmentVariables: [],
          }
        }
        this.updateDefinedSections()
      },
      updateDefinedSections () {
        this.envFilesDefined = Object.keys(this.localVersion.deploymentDefinition.envFiles ?? {}).length > 0
        this.envVarsDefined = (this.localVersion.deploymentDefinition.environmentVariables ?? []).length > 0
      },
      onLoadComposeFileClicked () {
        if (!this.uploadedComposeFile) {
          this.localVersion.deploymentDefinition.composeFile = 'No file chosen'
        } else {
          const reader = new FileReader()
          reader.readAsText(this.uploadedComposeFile)
          reader.onload = () => {
            this.localVersion.deploymentDefinition.composeFile = reader.result
            this.parseComposeFile(this.localVersion.deploymentDefinition.composeFile)
          }
        }
      },
      onLoadDotEnvFileClicked () {
        if (!this.uploadedDotEnvFile) {
          this.localVersion.deploymentDefinition.dotEnvFile.content = 'No File Chosen'
        } else {
          const reader = new FileReader()
          reader.readAsText(this.uploadedDotEnvFile)
          reader.onload = () => {
            this.localVersion.deploymentDefinition.dotEnvFile.content = reader.result
            this.localVersion.deploymentDefinition.dotEnvFile.environmentVariables = parseEnvFileContent(reader.result)
          }
        }
      },
      onLoadEnvFileClicked (envFileName) {
        if (!this.uploadedEnvFiles[envFileName]) {
          this.localVersion.deploymentDefinition.envFiles[envFileName].content = 'No file chosen'
        } else {
          console.log("env.list")
          const reader = new FileReader()
          reader.readAsText(this.uploadedEnvFiles[envFileName])
          reader.onload = () => {
            this.localVersion.deploymentDefinition.envFiles[envFileName].content = reader.result
            this.localVersion.deploymentDefinition.envFiles[envFileName].environmentVariables = parseEnvFileContent(reader.result)
          }
          console.log(this.localVersion.deploymentDefinition.envFiles[envFileName])
        }
      },
    },

  }
</script>