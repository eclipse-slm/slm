<template>
  <v-table class="slm-stack slm-options-table">
    <thead>
      <tr>
        <th />
        <th
          v-for="column in ['key', 'displayName', 'optionDescription', 'defaultValue', 'valueType', 'required', 'editable']"
          :key="column"
        >
          {{ $t(`catalog.wizard.${column}`) }}
        </th>
      </tr>
    </thead>
    <draggable
      :list="serviceOptionCategory.serviceOptions"
      tag="tbody"
      group="a"
      handle=".slm-drag"
    >
      <tr
        v-for="serviceOption in serviceOptionCategory.serviceOptions"
        :key="serviceOptionFieldName(serviceOption, '')"
      >
        <td>
          <v-icon
            icon="mdi-drag"
            class="slm-drag text-muted"
            :title="$t('catalog.wizard.drag')"
          />
        </td>
        <td
          class="mono"
          :data-label="$t('catalog.wizard.key')"
        >
          {{ serviceOption.key }}
        </td>
        <td
          :id="serviceOption.key + '_DisplayName_'"
          :data-label="$t('catalog.wizard.displayName')"
        >
          <Field
            v-slot="{ field, errors }"
            v-model="serviceOption.name"
            :name="serviceOptionFieldName(serviceOption, '_DisplayName_')"
            :rules="required"
          >
            <v-text-field
              v-bind="field"
              density="compact"
              hide-details="auto"
              :aria-label="$t('catalog.wizard.displayName')"
              :error-messages="errors"
              :model-value="serviceOption.name"
            />
          </Field>
        </td>
        <td
          :id="serviceOption.key + '_Desc'"
          :data-label="$t('catalog.wizard.optionDescription')"
        >
          <Field
            v-slot="{ field, errors }"
            v-model="serviceOption.description"
            :name="serviceOptionFieldName(serviceOption, '_Desc')"
            :rules="required"
          >
            <v-text-field
              v-bind="field"
              density="compact"
              hide-details="auto"
              :aria-label="$t('catalog.wizard.optionDescription')"
              :error-messages="errors"
              :model-value="serviceOption.description"
            />
          </Field>
        </td>
        <td
          :id="serviceOption.key + '_Value'"
          :data-label="$t('catalog.wizard.defaultValue')"
        >
          <span
            v-if="serviceOption.required && serviceOption.valueType !== 'AAS_SM_TEMPLATE'"
            class="text-muted"
          >{{ $t('catalog.wizard.setInOrder') }}</span>
          <service-option-value
            v-else
            :key="serviceOption.valueType"
            :service-option="serviceOption"
            definition-mode
            @update:service-option="Object.assign(serviceOption, $event)"
          />
        </td>
        <td
          :id="serviceOption.key + '_ValueType'"
          :data-label="$t('catalog.wizard.valueType')"
        >
          <v-select
            v-model="serviceOption.valueType"
            density="compact"
            hide-details
            :aria-label="$t('catalog.wizard.valueType')"
            :items="validatorList.map(value => ({value, title: $t(`catalog.wizard.types.${value}`)}))"
            :disabled="serviceOption.optionType === 'VOLUME' || serviceOption.optionType === 'PORT_MAPPING'"
            @update:model-value="onValueTypeChanged(serviceOption, $event)"
          />
        </td>
        <td
          :id="serviceOption.key + '_RequiredCheckbox'"
          :data-label="$t('catalog.wizard.required')"
        >
          <v-checkbox-btn
            v-model="serviceOption.required"
            class="d-inline-flex flex-grow-0"
            color="secondary"
            :aria-label="$t('catalog.wizard.required')"
            :disabled="FIXED_TYPES.includes(serviceOption.valueType)"
            @update:model-value="onServiceOptionRequiredChanged(serviceOption)"
          />
        </td>
        <td
          :id="serviceOption.key + '_EditableCheckbox'"
          :data-label="$t('catalog.wizard.editable')"
        >
          <v-checkbox-btn
            v-model="serviceOption.editable"
            class="d-inline-flex flex-grow-0"
            color="secondary"
            :aria-label="$t('catalog.wizard.editable')"
            :disabled="FIXED_TYPES.includes(serviceOption.valueType)"
            @update:model-value="onServiceOptionEditableChanged(serviceOption)"
          />
        </td>
      </tr>
    </draggable>
  </v-table>
  <p class="text-muted mt-3 mb-0">
    {{ $t('catalog.wizard.optionsHint') }}
  </p>
</template>

<script>
import {VueDraggableNext} from 'vue-draggable-next'
import ServiceOptionValue from "@/components/service_offerings/ServiceOptionValue.vue";
import {Field} from "vee-validate";
import {required} from "@/components/service_offerings/validation";
import {serviceOptionFieldName} from "@/components/service_offerings/wizard_service_offering_version/listEditors";

export default {
  name: "ServiceOptionsDefinitionTable",
  components: {
    draggable: VueDraggableNext,
    ServiceOptionValue,
    Field
  },
  props: {
    serviceOptionCategory: {
      type: Object,
      default: null
    },
  },
  setup(){
    return {
      required,
      FIXED_TYPES: ['SYSTEM_VARIABLE', 'DEPLOYMENT_VARIABLE', 'AAS_SM_TEMPLATE'],
    }
  },
  data() {
    return {
      validatorList: [
        "STRING",
        "PASSWORD",
        "BOOLEAN",
        "NUMBER",
        "INTEGER",
        "DECIMAL",
        "EMAIL",
        "IP",
        "ENUM",
        "AUTO_GENERATED_UUID",
        "PORT",
        "VOLUME",
        "AAS_SM_TEMPLATE",
        "SYSTEM_VARIABLE",
        "DEPLOYMENT_VARIABLE",
      ],
    };
  },
  methods: {
    serviceOptionFieldName,
    onServiceOptionRequiredChanged(serviceOption) {
      if (serviceOption.required) {
        serviceOption.editable = true;
        serviceOption.defaultValue = null;
      }
    },
    onServiceOptionEditableChanged(serviceOption) {
      if (!serviceOption.editable) {
        serviceOption.required = false;
      }
    },
    onValueTypeChanged(serviceOption, newValueType) {
      if (newValueType === "IP") {
        serviceOption.defaultValue = undefined;
      } else if (newValueType === "AAS_SM_TEMPLATE") {
        serviceOption.required = true;
        serviceOption.editable = true;
      }
    },
  },
};
</script>

<style lang="scss">
.slm-options-table {
  .v-input { min-width: 140px; padding: 6px 0; }
  .slm-drag { cursor: grab; }
}
</style>
