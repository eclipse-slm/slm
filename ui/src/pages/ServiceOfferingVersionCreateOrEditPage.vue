<template>
  <base-page-header
    :title="$t(editMode ? 'catalog.wizard.editVersion' : 'catalog.wizard.newVersion')"
    :text="serviceOfferingsStore.serviceOfferingById(serviceOfferingId)?.name"
    :back="{title: $t('catalog.vendors.title'), to: `/services/vendors/${serviceVendorId}`}"
  />
  <offerings-loader>
    <progress-circular v-if="!newServiceOfferingVersion" />
    <template v-else>
      <wizard-steps
        :current="currentStep"
        :steps="['common', 'deployment', 'options', 'requirements'].map(step => $t(`catalog.wizard.steps.${step}`))"
      />
      <!-- One root element, so that the page grid does not separate a step from its buttons -->
      <div :key="currentStep">
        <component
          :is="stepComponent"
          v-model:service-offering-version="newServiceOfferingVersion"
          :edit-mode="editMode"
          v-bind="stepProps"
          @step-canceled="onStepCanceled"
          @step-completed="onStepCompleted"
        />
      </div>
      <version-bill-of-materials-card
        v-if="currentStep === 1"
        v-model:file="bomFile"
        :offering-id="serviceOfferingId"
        :version-id="editMode ? serviceOfferingVersionId : null"
      />
    </template>
  </offerings-loader>
</template>

<script>
import '@/design/catalog.scss';
import OfferingsLoader from '@/components/service_offerings/OfferingsLoader.vue'
import VersionBillOfMaterialsCard from '@/components/service_offerings/bill_of_materials/VersionBillOfMaterialsCard.vue'
import WizardSteps from '@/components/service_offerings/wizard/WizardSteps.vue'
import Step1Common
  from '@/components/service_offerings/wizard_service_offering_version/ServiceOfferingVersionWizardStep1Common.vue'
import DockerContainer
  from '@/components/service_offerings/wizard_service_offering_version/ServiceOfferingVersionWizardStep2DeploymentDefinitionDockerContainer.vue'
import DockerCompose
  from '@/components/service_offerings/wizard_service_offering_version/ServiceOfferingVersionWizardStep2DeploymentDefinitionDockerCompose.vue'
import Kubernetes
  from '@/components/service_offerings/wizard_service_offering_version/ServiceOfferingVersionWizardStep2DeploymentDefinitionKubernetes.vue'
import FileArchive
  from '@/components/service_offerings/wizard_service_offering_version/ServiceOfferingVersionWizardStep2DeploymentDefinitionFileArchive.vue'
import Codesys
  from '@/components/service_offerings/wizard_service_offering_version/ServiceOfferingVersionWizardStep2DeploymentDefinitionCodesys.vue'
import Step3ServiceOptions
  from '@/components/service_offerings/wizard_service_offering_version/ServiceOfferingVersionWizardStep3ServiceOptions.vue'
import Step4Requirements
  from '@/components/service_offerings/wizard_service_offering_version/ServiceOfferingVersionWizardStep4Requirements.vue'
import ProgressCircular from "@/components/base/ProgressCircular.vue";
import {useServiceOfferingsStore} from "@/stores/serviceOfferingsStore";
import ServiceManagementClient from "@/api/service-management/service-management-client";
import logRequestError from "@/api/restApiHelper";
import {errorMessage} from "@/utils/changeRequests";
import {toApiVersion}
  from "@/components/service_offerings/wizard_service_offering_version/serviceOfferingVersionWizard";

const DEPLOYMENT_STEPS = {
  DOCKER_CONTAINER: DockerContainer,
  DOCKER_COMPOSE: DockerCompose,
  KUBERNETES: Kubernetes,
  FILE_ARCHIVE: FileArchive,
  CODESYS: Codesys,
}

export default {
    name: 'ServiceOfferingVersionCreatePage',

    components: {OfferingsLoader, ProgressCircular, VersionBillOfMaterialsCard, WizardSteps},
    props: {
      editMode: {
        type: Boolean,
        default: false
      },
      serviceOfferingId: {
        type: String,
        default: null
      },
      serviceOfferingVersionId: {
        type: String,
        default: null
      },
      serviceVendorId: {
        type: String,
        default: null
      }
    },
    setup(){
      return {serviceOfferingsStore: useServiceOfferingsStore()}
    },
    data () {
      return {
        currentStep: 1,
        saving: false,
        /** Bill of materials chosen for a new version, sent when it is created */
        bomFile: null,
        newServiceOfferingVersion: {
          id: null,
          serviceOfferingId: null,
          version: '1.0.0',
          serviceRepositories: [],
          serviceOptionCategories: [],
          deploymentDefinition: {
            deploymentType: null,

            environmentVariables: [],

            imageRepository: '',
            imageTag: '',
            restartPolicy: '',
            portMappings: [],
            volumes: [],
            labels: [],

            composeFile: '',
            dotEnvFile: {
              content: '',
              environmentVariables: [],
            },
            envFiles: {},

            manifestFile: '',

            uploadFile: '',
            applicationPath: '',
            archivePath: '',
            archiveFilename: '',
            sha256: ''
          },
          serviceRequirements: [],
          dependencies: []
        },
      }
    },

    computed: {
      stepComponent () {
        const deploymentType = this.newServiceOfferingVersion.deploymentDefinition.deploymentType
        return [Step1Common, DEPLOYMENT_STEPS[deploymentType], Step3ServiceOptions, Step4Requirements][this.currentStep - 1]
      },
      stepProps () {
        return {2: {serviceVendorId: this.serviceVendorId}, 4: {saving: this.saving}}[this.currentStep] ?? {}
      },
    },

    created () {
      if (this.editMode) {
        this.newServiceOfferingVersion = null
        ServiceManagementClient.serviceOfferingVersionsApi.getServiceOfferingVersionById(this.serviceOfferingId, this.serviceOfferingVersionId)
            .then(result => {
              const serviceOfferingVersion = result.data;
              const requirements = serviceOfferingVersion.serviceRequirements
              for(let requirementId = 0; requirementId < requirements.length; requirementId++) {
                const requirement = requirements[requirementId]
                requirement.id = requirementId
                for(let logicId = 0; logicId < requirement.logics.length; logicId++) {
                  const logic = requirement.logics[logicId]
                  logic.id = logicId
                  for(let propertyId = 0; propertyId < logic.properties.length; propertyId++) {
                    logic.properties[propertyId].id = propertyId
                  }
                  requirement.logics[logicId] = logic
                }
                requirements[requirementId] = requirement
              }
              serviceOfferingVersion.serviceRequirements = requirements
              this.newServiceOfferingVersion = serviceOfferingVersion
            }).catch(logRequestError)
      }
      else {
        this.newServiceOfferingVersion.serviceOfferingId = this.serviceOfferingId
      }
    },

    methods: {
      toVendor () {
        this.$router.push({ path: `/services/vendors/${this.serviceVendorId}` })
      },
      onStepCanceled (stepNumber) {
        if (stepNumber === 1) {
          this.toVendor()
        } else {
          this.currentStep--
        }
      },
      onStepCompleted (stepNumber) {
        if (stepNumber === 4) {
          this.save()
        } else {
          this.currentStep++
        }
      },
      async save () {
        const version = toApiVersion(this.newServiceOfferingVersion)
        const api = ServiceManagementClient.serviceOfferingVersionsApi
        this.saving = true
        try {
          if (!this.editMode && this.bomFile) {
            version.billOfMaterials = await this.bomFile.text()
          }
          const {data} = await (this.editMode
            ? api.createOrUpdateServiceOfferingVersionWithId(version.serviceOfferingId, version.id, version)
            : api.createServiceOfferingVersionWithAutoGeneratedId(version.serviceOfferingId, version))
          this.uploadFile(data)
          this.$toast.info(this.$t(this.editMode ? 'catalog.wizard.versionUpdated' : 'catalog.wizard.versionCreated'))
          this.serviceOfferingsStore.getServiceOfferings();
          this.toVendor()
        } catch (error) {
          // e.g. 409: the version is already in use and cannot be changed, create a new version instead
          this.$toast.error([this.$t('catalog.wizard.versionFailed'), errorMessage(error) ?? error.message].filter(Boolean).join(': '))
          logRequestError(error)
        } finally {
          this.saving = false
        }
      },
      /** Codesys application or archive, only if one was chosen: when editing, the stored file stays otherwise */
      uploadFile ({serviceOfferingId, serviceOfferingVersionId}) {
        const {deploymentType, uploadFile} = this.newServiceOfferingVersion.deploymentDefinition
        if (!['CODESYS', 'FILE_ARCHIVE'].includes(deploymentType) || !(uploadFile instanceof File)) {
          return
        }
        ServiceManagementClient.serviceOfferingVersionsApi
          .createOrUpdateServiceOfferingFileWithId(serviceOfferingId, serviceOfferingVersionId, uploadFile)
          .then(() => this.$toast.info(this.$t('catalog.wizard.uploaded')))
          .catch(error => {
            this.$toast.error([this.$t('catalog.wizard.uploadFailed'), errorMessage(error) ?? error.message].join(': '))
            logRequestError(error)
          })
      },
    },
  }
</script>
