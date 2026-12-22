<template>
  <ValidationForm
    v-slot="{ handleSubmit }"
    @submit="() => {}"
  >
    <base-material-card
      :title="$t('catalog.requirements.title')"
      :text="$t('catalog.requirements.text')"
    >
      <p
        v-if="localVersion.serviceRequirements.length === 0"
        class="text-muted"
      >
        {{ $t('catalog.requirements.none') }}
      </p>
      <section
        v-for="requirement in localVersion.serviceRequirements"
        :key="requirement.id"
        class="slm-requirement mb-4"
      >
        <div class="d-flex align-center ga-2 mb-3">
          <v-text-field
            v-model="requirement.name"
            :label="$t('catalog.wizard.name')"
            density="compact"
            hide-details
          />
          <v-btn
            icon="mdi-delete-outline"
            variant="text"
            size="small"
            :aria-label="$t('catalog.delete')"
            @click="onRequirementDeleteClicked(requirement)"
          />
        </div>

        <div
          v-for="logic in requirement.logics"
          :key="logic.id"
          class="slm-logic"
        >
          <div class="d-flex align-center ga-2 mb-3">
            <v-select
              v-model="logic.type"
              :items="logicList.map(value => ({value, title: $t(`catalog.requirements.${value}`)}))"
              :aria-label="$t('catalog.requirements.logic')"
              density="compact"
              hide-details
            />
            <v-btn
              icon="mdi-delete-outline"
              variant="text"
              size="small"
              :aria-label="$t('catalog.delete')"
              @click="onLogicDeleteClicked(requirement, logic)"
            />
          </div>
          <div
            v-for="property in logic.properties"
            :key="property.id"
            class="d-flex align-start ga-2 mb-4"
          >
            <div class="slm-field-row flex-grow-1">
              <v-text-field
                v-model="property.name"
                :label="$t('catalog.wizard.name')"
                density="compact"
                hide-details
              />
              <v-text-field
                v-model="property.value"
                :label="$t('RequirementLabels.PropertyValue')"
                density="compact"
                hide-details
              />
              <v-text-field
                v-model="property.semanticId"
                :label="$t('RequirementLabels.PropertySemanticId')"
                density="compact"
                hide-details
              />
              <v-combobox
                v-model="property.parentSubmodelsSemanticIds"
                :label="$t('RequirementLabels.ParentSubmodelsSemanticIds')"
                multiple
                chips
                closable-chips
                density="compact"
                hide-details
              />
            </div>
            <v-btn
              icon="mdi-delete-outline"
              variant="text"
              size="small"
              :aria-label="$t('catalog.delete')"
              @click="onPropertyDeleteClicked(logic, property)"
            />
          </div>
          <v-btn
            size="small"
            prepend-icon="mdi-plus"
            @click="onNewPropertyClicked(logic)"
          >
            {{ $t('buttons.AddProperty') }}
          </v-btn>
        </div>

        <v-btn
          size="small"
          prepend-icon="mdi-plus"
          @click="onNewLogicClicked(requirement)"
        >
          {{ $t('buttons.AddLogic') }}
        </v-btn>
      </section>

      <v-btn
        prepend-icon="mdi-plus"
        @click="onNewRequirementClicked"
      >
        {{ $t('buttons.AddRequirement') }}
      </v-btn>
    </base-material-card>

    <service-offering-version-dependencies-editor
      v-model="localVersion.dependencies"
      :service-offering-id="localVersion.serviceOfferingId"
    />

    <wizard-actions
      :back="$t('buttons.Back')"
      :next="$t(editMode ? 'catalog.save' : 'catalog.create')"
      :loading="saving"
      @back="$emit('step-canceled', stepNumber)"
      @next="handleSubmit(emitStepCompleted)"
    />
  </ValidationForm>
</template>

<script>
import serviceOfferingVersionStepMixin
  from '@/components/service_offerings/wizard_service_offering_version/serviceOfferingVersionStepMixin'
import {Form as ValidationForm} from "vee-validate";
import WizardActions from "@/components/service_offerings/wizard/WizardActions.vue";
import ServiceOfferingVersionDependenciesEditor
  from "@/components/service_offerings/bill_of_materials/ServiceOfferingVersionDependenciesEditor.vue";

/** Also unique after an entry in the middle was deleted */
const nextId = list => Math.max(-1, ...list.map(({id}) => id)) + 1

export default {
  name: 'ServiceOfferingVersionWizardStep4Requirements',
  components: {ValidationForm, WizardActions, ServiceOfferingVersionDependenciesEditor},
  mixins: [serviceOfferingVersionStepMixin],
  props: {
    editMode: {
      type: Boolean,
      default: false
    },
    serviceOfferingVersion: {
      type: Object,
      default: null
    },
    saving: {
      type: Boolean,
      default: false
    },
  },
  emits: ['step-canceled', 'step-completed', 'update:serviceOfferingVersion'],
  data() {
    return {
      stepNumber: 4,
      logicList: [
        'ANY',
        'ALL',
      ],
    }
  },
  methods: {
    onNewRequirementClicked() {
      this.localVersion.serviceRequirements.push({
        id: nextId(this.localVersion.serviceRequirements),
        name: 'NewRequirement' + (this.localVersion.serviceRequirements.length + 1),
        logics: [],
      })
    },
    onNewLogicClicked(requirement) {
      requirement.logics.push({
        id: nextId(requirement.logics),
        type: 'ANY',
        properties: [],
      })
    },
    onNewPropertyClicked(logic) {
      logic.properties.push({
        id: nextId(logic.properties),
        name: "NewProperty" + (logic.properties.length + 1),
        semanticId: "",
        parentSubmodelsSemanticIds: [],
        value: "",
      })
    },
    onRequirementDeleteClicked(requirement) {
      this.localVersion.serviceRequirements = this.localVersion.serviceRequirements.filter((r) => r !== requirement)
    },
    onLogicDeleteClicked(requirement, logic) {
      requirement.logics = requirement.logics.filter((l) => l !== logic)
    },
    onPropertyDeleteClicked(logic, property) {
      logic.properties = logic.properties.filter((p) => p !== property)
    },
    emitStepCompleted () {
      this.emitVersionUpdate()
      this.$emit('step-completed', this.stepNumber)
    },

  }
}
</script>

<style lang="scss">
.slm-logic {
  margin-bottom: 12px;
  padding: 0 0 12px 14px;
  border-left: 3px solid rgb(var(--v-theme-line));
}
</style>
