<template>
  <v-select
    :items="availableRepositories"
    item-value="id"
    :item-title="({address, username}) => `${address} (${username})`"
    :label="$t('catalog.wizard.registry')"
    :hint="$t('catalog.wizard.registryHint')"
    persistent-hint
    clearable
    :multiple="multiple"
    :chips="multiple"
    :closable-chips="multiple"
    :model-value="multiple ? modelValue ?? [] : modelValue?.[0] ?? null"
    @update:model-value="$emit('update:modelValue', [$event ?? []].flat())"
  />
</template>

<script>
import ServiceManagementClient from "@/api/service-management/service-management-client";
import logRequestError from "@/api/restApiHelper";

export default {
  name: 'ServiceRepositorySelect',
  props: {
    // Ids of the selected repositories, always an array (also when `multiple` is false)
    modelValue: {
      type: Array,
      default: () => []
    },
    serviceVendorId: {
      type: String,
      required: true,
    },
    multiple: {
      type: Boolean,
      default: false,
    },
  },
  emits: ['update:modelValue'],
  data () {
    return {
      availableRepositories: [],
    }
  },
  created () {
    ServiceManagementClient.serviceRepositoriesApi.getRepositories(this.serviceVendorId).then(response => {
      this.availableRepositories = response.data
    }).catch(logRequestError)
  },
}
</script>
