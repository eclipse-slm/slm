<template>
  <div>
    <v-text-field
      v-if="disabled"
      :disabled="disabled"
    />

    <Field
      v-else
      v-slot="{ field, errors }"
      :model-value="serviceOption.defaultValue"
      :name="serviceOptionFieldName(serviceOption, '_DEFAULT_VALUE')"
      :rules="validationRules"
      @update:model-value="onDefaultValueChanged"
    >
      <v-text-field
        v-if="serviceOption.valueType === 'STRING' ||
          serviceOption.valueType === 'PASSWORD' ||
          serviceOption.valueType === 'EMAIL' ||
          serviceOption.valueType === 'NUMBER' ||
          serviceOption.valueType === 'INTEGER' ||
          serviceOption.valueType === 'DECIMAL' ||
          serviceOption.valueType === 'PORT' ||
          serviceOption.valueType === 'VOLUME'"
        v-bind="field"
        :type="(serviceOption.valueType === 'INTEGER' || serviceOption.valueType === 'DECIMAL') ? 'number' : serviceOption.valueType === 'PASSWORD' ? 'password' : 'text'"
        required
        :clearable="serviceOption.editable || definitionMode"
        :readonly="!(serviceOption.editable || definitionMode)"
        :disabled="!(serviceOption.editable || definitionMode)"
        :error-messages="errors"
        :model-value="serviceOption.defaultValue"
      />

      <v-select
        v-if="serviceOption.valueType.startsWith('ENUM') && !definitionMode"
        :model-value="serviceOption.defaultValue"
        :items="serviceOption.valueOptions"
        :error-messages="errors"
        @update:model-value="onDefaultValueChanged"
      />

      <v-text-field
        v-if="serviceOption.valueType === 'IP'"
        v-bind="field"
        type="text"
        :clearable="serviceOption.editable || definitionMode"
        :readonly="!(serviceOption.editable || definitionMode)"
        :disabled="!(serviceOption.editable || definitionMode)"
        :error-messages="errors"
        :model-value="serviceOption.defaultValue"
      />


      <v-checkbox
        v-if="serviceOption.valueType === 'BOOLEAN'"
        :model-value="serviceOption.defaultValue"
        :readonly="!serviceOption.editable && !definitionMode"
        :error-messages="errors"
        @update:model-value="onDefaultValueChanged"
      />

      <!-- AAS !-->
      <v-select
        v-if="serviceOption.valueType === 'AAS_SM_TEMPLATE' && definitionMode"
        :model-value="serviceOption.defaultValue"
        placeholder="Select required submodel template"
        item-value="semanticId"
        item-title="name"
        :items="aasSubmodelTemplates"
        :error-messages="errors"
        @update:model-value="onDefaultValueChanged"
      />

      <v-select
        v-if="serviceOption.valueType === 'AAS_SM_TEMPLATE' && !definitionMode"
        :model-value="selectedAasSubmodelTemplateInstance"
        placeholder="Select AAS"
        item-value="id"
        item-title="name"
        :items="aasSubmodelTemplateInstances"
        :error-messages="errors"
        @update:model-value="onDefaultValueChanged"
      />

      <!-- System Variables !-->
      <v-select
        v-if="serviceOption.valueType === 'SYSTEM_VARIABLE' && definitionMode"
        :model-value="serviceOption.defaultValue"
        placeholder="Select system variable"
        item-value="key"
        item-title="name"
        :items="serviceManagementSystemVariables"
        :error-messages="errors"
        @update:model-value="onDefaultValueChanged"
      />

      <v-tooltip
        v-if="serviceOption.valueType === 'SYSTEM_VARIABLE' && !definitionMode"
        location="bottom"
      >
        <template #activator="{ props }">
          <div
            v-bind="props"
          >
            <v-text-field
              :model-value="valueOfTemplateVariable(serviceOption.defaultValue)"
              :readonly="true"
              :disabled="true"
            />
          </div>
        </template>
        <span>Template variables cannot be edited</span>
      </v-tooltip>

      <!-- Deployment Variables !-->
      <v-select
        v-if="serviceOption.valueType === 'DEPLOYMENT_VARIABLE' && definitionMode"
        :model-value="serviceOption.defaultValue"
        placeholder="Select deployment variable"
        item-value="key"
        item-title="prettyName"
        :items="serviceManagementDeploymentVariables"
        :error-messages="errors"
        @update:model-value="onDefaultValueChanged"
      />

      <v-tooltip
        v-if="serviceOption.valueType === 'DEPLOYMENT_VARIABLE' && !definitionMode"
        location="bottom"
      >
        <template #activator="{ props }">
          <div
            v-bind="props"
          >
            <v-text-field
              :model-value="serviceOption.defaultValue"
              :readonly="true"
              :disabled="true"
            />
          </div>
        </template>
        <span>Deployment variables cannot be edited</span>
      </v-tooltip>
    </Field>
  </div>
</template>

<script>
import {serviceOptionMixin} from '@/utils/serviceOptionUtil'
import * as yup from 'yup'

import {Field} from "vee-validate";
import {serviceOptionFieldName} from "@/components/service_offerings/wizard_service_offering_version/listEditors";
import {useServiceOfferingsStore} from "@/stores/serviceOfferingsStore";
import {useResourceDevicesStore} from "@/stores/resourceDevicesStore";
import ResourceManagementClient from "@/api/resource-management/resource-management-client";
import logRequestError from "@/api/restApiHelper";
import {encodeAasId} from "@/utils/aasId";

export default {
    name: 'ServiceOptionValue',
    components: {
      Field
    },
    mixins: [serviceOptionMixin],
    props: {
      serviceOption: {
        type: Object,
        default: null
      },
      disabled: {
        type: Boolean,
        default: false
      },
      definitionMode: {
        type: Boolean,
        default: false
      }
    },
    emits: ['update:serviceOption'],
    setup(){
      const serviceOfferingsStore = useServiceOfferingsStore();
      const resourceDevicesStore = useResourceDevicesStore();
      return {serviceOfferingsStore, resourceDevicesStore};
    },
    data () {
      return {
        aasSubmodelTemplates: [],
        aasSubmodelTemplateInstances: [],
      }
    },
    computed: {
      isAasSubmodelTemplateOrder() {
        return this.serviceOption.valueType === 'AAS_SM_TEMPLATE' && !this.definitionMode
      },
      // When ordering, the value starts as the semantic id of the template: show it as empty until an instance is chosen
      selectedAasSubmodelTemplateInstance() {
        const value = this.serviceOption.defaultValue
        return this.aasSubmodelTemplateInstances.some(instance => instance.id === value) ? value : null
      },
      validationRules() {
        if (this.isAasSubmodelTemplateOrder) {
          return yup.string().nullable().test('aas-instance', 'Select an AAS',
              value => this.aasSubmodelTemplateInstances.some(instance => instance.id === value))
        }
        return this.getValidationRulesForServiceOption(this.serviceOption, this.definitionMode)
      },
      serviceManagementSystemVariables() {
        return this.serviceOfferingsStore.serviceManagementSystemVariables
      },
      serviceManagementDeploymentVariables () {
        return this.serviceOfferingsStore.serviceManagementDeploymentVariables
      },
    },
    created() {
      if (this.serviceOption.valueType === 'AAS_SM_TEMPLATE' && this.definitionMode) {
        // Known submodel templates are configured in the Resource Management (slm.aas.submodel-templates), the list may be empty
        ResourceManagementClient.submodelTemplatesRestControllerApi.getSubmodelTemplates()
            .then(response => {
              this.aasSubmodelTemplates = response.data ?? [];
            }).catch(logRequestError)
      }
      // When ordering, the default value of an AAS_SM_TEMPLATE option is the semantic id of the submodel template that
      // was selected in the definition, the user selects one of its instances. The endpoint expects the semantic id
      // Base64URL-encoded.
      if (this.serviceOption.valueType === 'AAS_SM_TEMPLATE' && !this.definitionMode && this.serviceOption.defaultValue) {
        ResourceManagementClient.submodelTemplatesRestControllerApi.getSubmodelTemplateInstancesBySemanticId(encodeAasId(this.serviceOption.defaultValue))
            .then(response => {
              if(response.data){
                this.aasSubmodelTemplateInstances = response.data;
              }
            }).catch(logRequestError)
      }
    },
    methods: {
      serviceOptionFieldName,
      onDefaultValueChanged (defaultValue) {
        this.$emit('update:serviceOption', { ...this.serviceOption, defaultValue })
      },
      ipValueChanged (value) {
        console.log(value)
      },
      valueOfTemplateVariable(templateVariableKey) {
        return this.serviceOfferingsStore.valueOfTemplateVariable(templateVariableKey)
      },
    },
  }
</script>
