<template>
  <Field
    v-slot="{ field, errors }"
    :model-value="newServiceOffering.deploymentDefinition.restartPolicy"
    name="Restart Policy"
    :rules="required"
    @update:model-value="updateDeploymentDefinition('restartPolicy', $event)"
  >
    <v-select
      v-bind="field"
      :label="$t('catalog.wizard.restartPolicy')"
      :items="['ALWAYS', 'UNLESS_STOPPED', 'ON_FAILURE', 'NONE'].map(value => ({value, title: $t(`catalog.wizard.restart.${value}`)}))"
      :error-messages="errors"
      :model-value="newServiceOffering.deploymentDefinition.restartPolicy || null"
    />
  </Field>
</template>

<script>
import {Field} from "vee-validate";
import {required} from "@/components/service_offerings/validation";

export default {
    name: 'DockerContainerRestartPolicy',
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
