<template>
  <div class="slm-field-row">
    <Field
      v-for="[key, placeholder] in [['imageRepository', 'registry:port/my-image'], ['imageTag', 'latest']]"
      :key="key"
      v-slot="{ field, errors }"
      :model-value="newServiceOffering.deploymentDefinition[key]"
      :name="key"
      :rules="required"
      @update:model-value="updateDeploymentDefinition(key, $event)"
    >
      <v-text-field
        v-bind="field"
        :label="$t(`catalog.wizard.${key}`)"
        :placeholder="placeholder"
        clearable
        :error-messages="errors"
        :model-value="newServiceOffering.deploymentDefinition[key]"
      />
    </Field>
  </div>
</template>

<script>
import {Field} from "vee-validate";
import {required} from "@/components/service_offerings/validation";

export default {
    name: 'DockerContainerImageName',
    components: {Field},
    props: {
      newServiceOffering: {
        type: Object,
        default: null
      }
    },
    emits: ['update:newServiceOffering'],
    setup: () => ({required}),
    methods: {
      updateDeploymentDefinition (key, value) {
        this.$emit('update:newServiceOffering', {
          ...this.newServiceOffering,
          deploymentDefinition: { ...this.newServiceOffering.deploymentDefinition, [key]: value },
        })
      },
    },
  }
</script>
