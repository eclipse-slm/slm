<template>
  <ValidationForm @submit="onNextButtonClicked">
    <base-material-card class="slm-narrow">
      <Field
        v-slot="{ field, errors }"
        v-model="localVersion.version"
        name="Version"
        :rules="versionRule"
      >
        <v-text-field
          v-bind="field"
          :label="$t('catalog.version')"
          class="mt-2 mb-2"
          :error-messages="errors"
          :model-value="localVersion.version"
        />
      </Field>

      <Field
        v-slot="{ field, errors }"
        v-model="localVersion.deploymentDefinition.deploymentType"
        name="Service Deployment"
        :rules="required"
      >
        <v-select
          v-bind="field"
          v-model="localVersion.deploymentDefinition.deploymentType"
          :items="serviceOfferingsStore.serviceOfferingDeploymentTypes"
          item-title="prettyName"
          item-value="value"
          :label="$t('catalog.wizard.deploymentType')"
          :hint="editMode ? $t('catalog.wizard.deploymentTypeFixed') : undefined"
          :persistent-hint="editMode"
          :readonly="editMode"
          :error-messages="errors"
        />
      </Field>
    </base-material-card>

    <wizard-actions
      submit
      class="slm-narrow"
      :back="$t('buttons.Cancel')"
      :next="$t('catalog.next')"
      @back="$emit('step-canceled', stepNumber)"
    />
  </ValidationForm>
</template>

<script>
import {Field, Form as ValidationForm} from "vee-validate";
import serviceOfferingVersionStepMixin
  from '@/components/service_offerings/wizard_service_offering_version/serviceOfferingVersionStepMixin'
import {required} from "@/components/service_offerings/validation";
import WizardActions from "@/components/service_offerings/wizard/WizardActions.vue";
import {useServiceOfferingsStore} from "@/stores/serviceOfferingsStore";

export default {
  name: 'ServiceOfferingVersionWizardStep1Common',
  components: {Field, ValidationForm, WizardActions},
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
  },
  emits: ['step-canceled', 'step-completed', 'update:serviceOfferingVersion'],
  setup(){
    return {required, serviceOfferingsStore: useServiceOfferingsStore()}
  },
  data () {
    return {
      stepNumber: 1,
    }
  },
  methods: {
    async versionRule (value) {
      const filled = await required(value)
      if (filled !== true || this.editMode) {
        return filled
      }
      const offering = this.serviceOfferingsStore.serviceOfferingById(this.localVersion.serviceOfferingId)
      return !offering?.versions?.some(({version}) => version === value) || this.$t('catalog.wizard.versionUsed')
    },
    onNextButtonClicked () {
      this.emitVersionUpdate()
      this.$emit('step-completed', this.stepNumber)
    },
  }
}
</script>
