<template>
  <v-text-field
    v-if="disabled"
    :label="label"
    disabled
    :hide-details="definitionMode"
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
      v-if="TEXT_TYPES.includes(serviceOption.valueType)"
      v-bind="{...field, ...common(errors)}"
      :type="inputType"
      :clearable="changeable"
      :readonly="!changeable"
      :disabled="!changeable"
      :model-value="serviceOption.defaultValue"
    />

    <v-select
      v-else-if="serviceOption.valueType.startsWith('ENUM') && !definitionMode"
      v-bind="common(errors)"
      :model-value="serviceOption.defaultValue"
      :items="serviceOption.valueOptions"
      @update:model-value="onDefaultValueChanged"
    />

    <v-checkbox
      v-else-if="serviceOption.valueType === 'BOOLEAN'"
      v-bind="common(errors)"
      :model-value="String(serviceOption.defaultValue) === 'true'"
      :readonly="!changeable"
      @update:model-value="onDefaultValueChanged"
    />

    <!-- In the definition the submodel template, in an order one of its instances -->
    <v-select
      v-else-if="serviceOption.valueType === 'AAS_SM_TEMPLATE'"
      v-bind="common(errors)"
      :model-value="definitionMode ? serviceOption.defaultValue : selectedAasSubmodelTemplateInstance"
      :placeholder="$t(definitionMode ? 'catalog.options.selectTemplate' : 'catalog.options.selectAas')"
      :item-value="definitionMode ? 'semanticId' : 'id'"
      item-title="name"
      :items="definitionMode ? aasSubmodelTemplates : aasSubmodelTemplateInstances"
      @update:model-value="onDefaultValueChanged"
    />

    <v-select
      v-else-if="variables && definitionMode"
      v-bind="common(errors)"
      :model-value="serviceOption.defaultValue"
      :placeholder="$t('catalog.options.selectVariable')"
      item-value="key"
      :item-title="serviceOption.valueType === 'SYSTEM_VARIABLE' ? 'name' : 'prettyName'"
      :items="variables"
      @update:model-value="onDefaultValueChanged"
    />

    <v-text-field
      v-else-if="variables"
      :label="label"
      :hint="[hint, $t('catalog.options.variableFixed')].filter(Boolean).join(' · ')"
      persistent-hint
      :model-value="serviceOption.valueType === 'SYSTEM_VARIABLE' ? systemVariableValue : serviceOption.defaultValue"
      disabled
    />

    <v-text-field
      v-else-if="serviceOption.valueType === 'AUTO_GENERATED_UUID' && !definitionMode"
      :label="label"
      :hint="hint"
      persistent-hint
      :model-value="$t('catalog.options.generated')"
      disabled
    />
  </Field>
</template>

<script>
import {serviceOptionMixin} from '@/utils/serviceOptionUtil'
import {Field} from "vee-validate";
import {rule} from "@/components/service_offerings/validation";
import {serviceOptionFieldName} from "@/components/service_offerings/wizard_service_offering_version/listEditors";
import {useServiceOfferingsStore} from "@/stores/serviceOfferingsStore";
import ResourceManagementClient from "@/api/resource-management/resource-management-client";
import logRequestError from "@/api/restApiHelper";
import {encodeAasId} from "@/utils/aasId";

/** Field for the value of a service option: its default in the definition of a version, its value in an order. */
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
      label: {
        type: String,
        default: undefined
      },
      hint: {
        type: String,
        default: undefined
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
      return {
        serviceOfferingsStore: useServiceOfferingsStore(),
        TEXT_TYPES: ['STRING', 'PASSWORD', 'EMAIL', 'NUMBER', 'INTEGER', 'DECIMAL', 'PORT', 'VOLUME', 'IP'],
      };
    },
    data () {
      return {
        aasSubmodelTemplates: [],
        aasSubmodelTemplateInstances: [],
      }
    },
    computed: {
      changeable() {
        return Boolean(this.serviceOption.editable || this.definitionMode)
      },
      inputType() {
        return {INTEGER: 'number', DECIMAL: 'number', PASSWORD: 'password'}[this.serviceOption.valueType] ?? 'text'
      },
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
          return value => this.aasSubmodelTemplateInstances.some(instance => instance.id === value)
            || this.$t('catalog.options.selectAas')
        }
        return rule(this.getValidationRulesForServiceOption(this.serviceOption, this.definitionMode))
      },
      /** Variables to choose from, undefined for all other types */
      variables() {
        return {
          SYSTEM_VARIABLE: this.serviceOfferingsStore.serviceManagementSystemVariables,
          DEPLOYMENT_VARIABLE: this.serviceOfferingsStore.serviceManagementDeploymentVariables,
        }[this.serviceOption.valueType]
      },
      systemVariableValue() {
        return this.variables?.find(variable => variable.key === this.serviceOption.defaultValue)?.value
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
      if (this.isAasSubmodelTemplateOrder && this.serviceOption.defaultValue) {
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
      common(errors) {
        return {
          label: this.label,
          hint: this.hint,
          persistentHint: Boolean(this.hint),
          errorMessages: errors,
          hideDetails: this.definitionMode ? 'auto' : false,
        }
      },
      onDefaultValueChanged (defaultValue) {
        // The clear button sends null, which is no valid text: same value as deleting the text
        const value = defaultValue === null && this.TEXT_TYPES.includes(this.serviceOption.valueType) ? '' : defaultValue
        this.$emit('update:serviceOption', { ...this.serviceOption, defaultValue: value })
      },
    },
  }
</script>
