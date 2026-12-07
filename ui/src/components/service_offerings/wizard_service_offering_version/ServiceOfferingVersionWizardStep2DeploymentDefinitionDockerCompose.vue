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
        v-if="uploadedComposeFile"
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
import { parse as parseYaml } from 'yaml'
import { parse } from 'dot-properties'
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
    mounted() {
      if (this.editMode) {
        this.parseComposeFile(this.localVersion.deploymentDefinition.composeFile)
        this.localVersion.serviceOptionCategories.forEach(serviceOptionCategory => {
          serviceOptionCategory.serviceOptions.forEach(serviceOption => {
            if (serviceOption.optionType === "ENVIRONMENT_VARIABLE") {
              const serviceName = serviceOption.relation.split("|")[0]
              const envVarKey = serviceOption.relation.split("|")[1]
              const envVar = this.localVersion.deploymentDefinition.environmentVariables
                  .find(envVar => envVar.key === envVarKey && envVar.serviceName === serviceName);
              envVar.isServiceOption = true
            }
          })
        })
      }
    },
    methods: {
      onCancelButtonClicked () {
        this.$emit('step-canceled', this.stepNumber)
      },
      onNextButtonClicked () {
        const serviceOptions = []
        this.localVersion.deploymentDefinition.environmentVariables.forEach((envVar) => {
          if (envVar.isServiceOption === true) {
            serviceOptions.push({
              relation: `${envVar.serviceName}`,
              key: envVar.key,
              name: envVar.key,
              description: '',
              optionType: 'ENVIRONMENT_VARIABLE',
              valueType: 'STRING',
              value: envVar.value,
              required: false,
              editable: false,
            })
          }
        })

        this.localVersion.serviceOptionCategories = []
        this.localVersion.serviceOptionCategories.push({
          id: 1,
          name: 'Common',
          serviceOptions: serviceOptions,
        })

        // Generate service options from .env file
        const serviceOptionsOfDotEnvFile = []
        if (this.localVersion.deploymentDefinition.dotEnvFile) {
          this.localVersion.deploymentDefinition.dotEnvFile.environmentVariables.forEach((envVarOfDotEnvFile) => {
            if (envVarOfDotEnvFile.isServiceOption === true) {
              serviceOptionsOfDotEnvFile.push({
                relation: '.env',
                key: envVarOfDotEnvFile.key,
                name: envVarOfDotEnvFile.key,
                description: '',
                optionType: 'ENVIRONMENT_VARIABLE',
                valueType: 'string',
                value: envVarOfDotEnvFile.value,
                required: false,
                editable: false,
              })
            }
          })

          if (serviceOptionsOfDotEnvFile.length > 0) {
            this.localVersion.serviceOptionCategories.push({
              id: this.localVersion.serviceOptionCategories.length + 1,
              name: '.env',
              serviceOptions: serviceOptionsOfDotEnvFile,
            })
          }
        }

        // Generate service options from env files
        for (const envFileName in this.localVersion.deploymentDefinition.envFiles) {
          const serviceOptionsOfEnvFile = []
          this.localVersion.deploymentDefinition.envFiles[envFileName].environmentVariables.forEach((envVarOfEnvFile) => {
            if (envVarOfEnvFile.isServiceOption === true) {
              serviceOptionsOfEnvFile.push({
                relation: envFileName,
                key: envVarOfEnvFile.key,
                name: envVarOfEnvFile.key,
                description: '',
                optionType: 'ENVIRONMENT_VARIABLE',
                valueType: 'STRING',
                value: envVarOfEnvFile.value,
                required: false,
                editable: false,
              })
            }
          })
          this.localVersion.serviceOptionCategories.push({
            id: this.localVersion.serviceOptionCategories.length + 1,
            name: envFileName,
            serviceOptions: serviceOptionsOfEnvFile,
          })
        }

        this.emitVersionUpdate()

        this.$emit('step-completed', this.stepNumber)
      },
      parseComposeFile (composeFileContent) {
        const parsedComposeFile = parseYaml(composeFileContent)
        let envFilesDefined = false
        let envVarsDefined = false
        this.localVersion.deploymentDefinition.envFiles = {}
        this.localVersion.deploymentDefinition.environmentVariables = []
        for (const serviceName in parsedComposeFile.services) {
          const service = parsedComposeFile.services[serviceName]
          // Check if environment files are defined
          if ('env_file' in service) {
            service.env_file.forEach((envFileName) => {

              this.localVersion.deploymentDefinition.envFiles[envFileName] = {
                fileName: envFileName,
                content: '',
                environmentVariables: [],
              }

              envFilesDefined = true
            })
          }
          // Check if environment variables are defined
          if ('environment' in service) {
            for (const envVar in service.environment) {
              if (Array.isArray(service.environment)) {
                const envVarKey = service.environment[envVar].split('=')[0]
                const envVarValue = service.environment[envVar].split('=')[1]
                this.localVersion.deploymentDefinition.environmentVariables.push({
                  key: envVarKey,
                  value: envVarValue,
                  serviceName: serviceName,
                })
              } else {
                this.localVersion.deploymentDefinition.environmentVariables.push({
                  key: envVar,
                  value: service.environment[envVar],
                  serviceName: serviceName,
                })
              }
              envVarsDefined = true
            }
          }
        }
        this.envFilesDefined = envFilesDefined
        this.envVarsDefined = envVarsDefined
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
            const parsedVariables = parse(reader.result)
            this.localVersion.deploymentDefinition.dotEnvFile.environmentVariables = []
            for (const envVar in parsedVariables) {
              this.localVersion.deploymentDefinition.dotEnvFile.environmentVariables.push({
                key: envVar,
                value: parsedVariables[envVar],
              })
            }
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
            const parsedVariables = parse(reader.result)
            this.localVersion.deploymentDefinition.envFiles[envFileName].environmentVariables = []
            for (const envVar in parsedVariables) {
              if (this.localVersion.deploymentDefinition.envFiles[envFileName].environmentVariables
                  .filter(ev => ev.key === envVar).length === 0) {
                this.localVersion.deploymentDefinition.envFiles[envFileName].environmentVariables.push({
                  key: envVar,
                  value: parsedVariables[envVar],
                })
              }
            }
          }
          console.log(this.localVersion.deploymentDefinition.envFiles[envFileName])
        }
      },
    },

  }
</script>