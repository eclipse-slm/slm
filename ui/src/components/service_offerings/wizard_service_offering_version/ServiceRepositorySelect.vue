<template>
  <v-row>
    <v-col>
      <v-row>
        <v-col cols="3">
          <v-list-subheader>
            {{ label }}
            <v-tooltip location="bottom">
              <template #activator="{ props }">
                <v-icon
                  class="mx-3"
                  color="secondary"
                  theme="dark"
                  v-bind="props"
                  @click.stop
                >
                  mdi-information
                </v-icon>
              </template>
              <span>Credentials for Docker Registry used during service deployment.</span>
            </v-tooltip>
          </v-list-subheader>
        </v-col>
        <v-col cols="9">
          <v-select
            :items="availableRepositories"
            item-value="id"
            :multiple="multiple"
            :item-title="item => `${item.address} (Username: ${item.username})`"
            :chips="multiple"
            :closable-chips="multiple"
            :model-value="selectedRepositories"
            @update:model-value="onSelectedRepositoriesChanged"
          />
        </v-col>
      </v-row>
    </v-col>
  </v-row>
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
      label: {
        type: String,
        default: 'Service Repository Credentials',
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
    computed: {
      selectedRepositories () {
        const selected = this.modelValue ?? []
        return this.multiple ? selected : (selected[0] ?? null)
      },
    },
    created () {
      this.loadRepositories()
    },
    methods: {
      onSelectedRepositoriesChanged (selectedRepositories) {
        if (!Array.isArray(selectedRepositories)) {
          selectedRepositories = selectedRepositories == null ? [] : [selectedRepositories]
        }
        this.$emit('update:modelValue', selectedRepositories)
      },
      loadRepositories () {


        ServiceManagementClient.serviceRepositoriesApi.getRepositories(this.serviceVendorId).then(
          response => {
            this.availableRepositories = response.data
          },
        ).catch(logRequestError)
      },
    },
  }
</script>
