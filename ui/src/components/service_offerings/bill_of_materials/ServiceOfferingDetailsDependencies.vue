<template>
  <base-material-card
    :title="$t('OfferingDependencies.Title')"
    :text="$t('OfferingDependencies.Hint')"
  >
    <p
      v-if="dependencies.length === 0"
      class="text-muted mb-0"
    >
      {{ $t('OfferingDependencies.None') }}
    </p>
    <v-table
      v-else
      class="slm-stack"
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
          <td>
            <router-link :to="`/services/offerings/${dependency.serviceOfferingId}`">
              {{ offeringName(dependency.serviceOfferingId) }}
            </router-link>
          </td>
          <td
            class="mono"
            :data-label="$t('OfferingDependencies.VersionRange')"
          >
            {{ dependency.versionRange || '*' }}
          </td>
          <td :data-label="$t('OfferingDependencies.Scope')">
            {{ $t('OfferingDependencies.' + (dependency.scope || 'ANY')) }}
          </td>
        </tr>
      </tbody>
    </v-table>
  </base-material-card>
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
