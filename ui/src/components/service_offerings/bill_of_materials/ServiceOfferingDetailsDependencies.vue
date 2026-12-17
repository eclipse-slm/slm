<template>
  <v-container>
    <base-material-card
      flat
      width="100%"
      color="secondary"
    >
      <template #heading>
        {{ $t('OfferingDependencies.Title') }}
      </template>
      <v-card-text>
        <div class="mb-2">
          {{ $t('OfferingDependencies.Hint') }}
        </div>
        <div v-if="dependencies.length === 0">
          {{ $t('OfferingDependencies.None') }}
        </div>
        <v-table
          v-else
          density="compact"
        >
          <thead>
            <tr>
              <th>{{ $t('OfferingDependencies.ServiceOffering') }}</th>
              <th>{{ $t('OfferingDependencies.VersionRange') }}</th>
              <th>{{ $t('OfferingDependencies.Scope') }}</th>
            </tr>
          </thead>
          <tbody>
            <tr
              v-for="(dependency, index) in dependencies"
              :key="index"
            >
              <td>{{ offeringName(dependency.serviceOfferingId) }}</td>
              <td><code>{{ dependency.versionRange || '*' }}</code></td>
              <td>{{ $t('OfferingDependencies.' + (dependency.scope || 'ANY')) }}</td>
            </tr>
          </tbody>
        </v-table>
      </v-card-text>
    </base-material-card>
  </v-container>
</template>

<script>
import ServiceManagementClient from "@/api/service-management/service-management-client";
import logRequestError from "@/api/restApiHelper";
import {useServiceOfferingsStore} from "@/stores/serviceOfferingsStore";

export default {
  name: 'ServiceOfferingDetailsDependencies',
  props: {
    serviceOffering: { type: Object, default: null },
    serviceOfferingVersionId: { type: String, default: null }
  },
  setup () {
    const serviceOfferingsStore = useServiceOfferingsStore()
    return {serviceOfferingsStore}
  },
  data () {
    return {
      dependencies: [],
    }
  },
  watch: {
    serviceOfferingVersionId () {
      this.loadDependencies()
    }
  },
  mounted () {
    this.loadDependencies()
  },
  methods: {
    loadDependencies () {
      this.dependencies = []
      if (!this.serviceOfferingVersionId) {
        return
      }
      ServiceManagementClient.serviceOfferingVersionsApi.getServiceOfferingVersionById(this.serviceOffering.id, this.serviceOfferingVersionId)
        .then(response => {
          this.dependencies = response.data.dependencies ?? []
        }).catch(logRequestError)
    },
    offeringName (serviceOfferingId) {
      return this.serviceOfferingsStore.serviceOfferingById(serviceOfferingId)?.name ?? serviceOfferingId
    },
  }
}
</script>
