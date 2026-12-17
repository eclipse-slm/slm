<template>
  <base-material-card color="secondary">
    <template #heading>
      {{ $t('OfferingDependencies.Title') }}
    </template>
    <v-card-text>
      <div class="mb-2">
        {{ $t('OfferingDependencies.Hint') }}
      </div>
      <v-row
        v-for="(dependency, index) in modelValue"
        :key="index"
        dense
        align="center"
      >
        <v-col
          cols="12"
          md="5"
        >
          <v-select
            :model-value="dependency.serviceOfferingId"
            :items="offeringItems"
            item-title="name"
            item-value="id"
            :label="$t('OfferingDependencies.ServiceOffering')"
            density="compact"
            @update:model-value="update(index, { serviceOfferingId: $event })"
          />
        </v-col>
        <v-col
          cols="12"
          md="3"
        >
          <v-text-field
            :model-value="dependency.versionRange"
            :label="$t('OfferingDependencies.VersionRange')"
            :hint="$t('OfferingDependencies.VersionRangeHint')"
            :rules="[v => isValidVersionRange(v) || $t('OfferingDependencies.InvalidVersionRange')]"
            density="compact"
            @update:model-value="update(index, { versionRange: $event })"
          />
        </v-col>
        <v-col
          cols="10"
          md="3"
        >
          <v-select
            :model-value="dependency.scope"
            :items="scopeItems"
            :label="$t('OfferingDependencies.Scope')"
            density="compact"
            @update:model-value="update(index, { scope: $event })"
          />
        </v-col>
        <v-col
          cols="2"
          md="1"
        >
          <v-btn
            icon="mdi-delete"
            size="small"
            @click="remove(index)"
          />
        </v-col>
      </v-row>
      <v-btn
        color="secondary"
        prepend-icon="mdi-plus"
        @click="add"
      >
        {{ $t('OfferingDependencies.Add') }}
      </v-btn>
    </v-card-text>
  </base-material-card>
</template>

<script>
import {useServiceOfferingsStore} from "@/stores/serviceOfferingsStore";
import {isValidVersionRange} from "@/components/service_offerings/bill_of_materials/billOfMaterials";

/** Edits the dependencies of a service offering version on other service offerings (v-model: list of dependencies) */
export default {
  name: 'ServiceOfferingVersionDependenciesEditor',
  props: {
    modelValue: { type: Array, default: () => [] },
    /** The offering of the edited version, not offered as dependency */
    serviceOfferingId: { type: String, default: null },
  },
  emits: ['update:modelValue'],
  setup () {
    const serviceOfferingsStore = useServiceOfferingsStore()
    return {serviceOfferingsStore}
  },
  computed: {
    offeringItems () {
      return this.serviceOfferingsStore.serviceOfferings
        .filter(offering => offering.id !== this.serviceOfferingId)
        .map(offering => ({ id: offering.id, name: offering.name }))
    },
    scopeItems () {
      return ['SAME_RESOURCE', 'ANY'].map(scope => ({ title: this.$t('OfferingDependencies.' + scope), value: scope }))
    },
  },
  mounted () {
    if (this.serviceOfferingsStore.serviceOfferings.length === 0) {
      this.serviceOfferingsStore.getServiceOfferings()
    }
  },
  methods: {
    isValidVersionRange,
    emit (dependencies) {
      this.$emit('update:modelValue', dependencies)
    },
    add () {
      this.emit([...this.modelValue, { serviceOfferingId: null, versionRange: '', scope: 'SAME_RESOURCE' }])
    },
    remove (index) {
      this.emit(this.modelValue.filter((_, i) => i !== index))
    },
    update (index, change) {
      this.emit(this.modelValue.map((dependency, i) => i === index ? { ...dependency, ...change } : dependency))
    },
  }
}
</script>
