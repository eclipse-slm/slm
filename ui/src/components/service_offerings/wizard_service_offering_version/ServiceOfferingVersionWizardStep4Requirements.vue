<template>
  <div>
    <ValidationForm
      ref="observer"
      v-slot="{ meta, handleSubmit, validate }"
    >
      <div
        v-for="requirement in localVersion.serviceRequirements"
        :key="requirement.id"
      >
        <base-material-card color="secondary">
          <template #heading>
            <v-row class="my-1">
              <v-text-field
                v-model="requirement.name"
                class="mx-6"
                density="compact"
              />
              <v-btn
                icon="mdi-delete"
                size="small"
                class="mx-4"
                @click="onRequirementDeleteClicked(requirement)"
              />
            </v-row>
          </template>
          <v-tabs
            v-model="requirement.activeLogic"
          >
            <v-tab
              v-for="logic in requirement.logics"
              :key="logic.id"
              :value="logic.id"
            >
              <v-row>
                <v-col cols="10">
                  <v-select
                    v-model="logic.type"
                    :items="logicList"
                    density="compact"
                  />
                </v-col>
                <v-col cols="2">
                  <v-btn
                    icon="mdi-delete"
                    size="small"
                    class="mx-4"
                    @click="onLogicDeleteClicked(requirement, logic)"
                  />
                </v-col>
              </v-row>
            </v-tab>
            <v-btn
              prepend-icon="mdi-plus"
              color="secondary"
              @click="onNewLogicClicked(requirement)"
            >
              {{ $t('buttons.AddLogic') }}
            </v-btn>
          </v-tabs>
          <v-card-text>
            <v-window v-model="requirement.activeLogic">
              <v-window-item
                v-for="logic in requirement.logics"
                :key="logic.id"
                :value="logic.id"
              >
                <v-card
                  v-for="property in logic.properties"
                  :key="property.id"
                  class="mt-0"
                >
                  <v-card-title>
                    <v-row>
                      <v-col cols="11">
                        <v-text-field
                          v-model="property.name"
                          density="compact"
                        />
                      </v-col>
                      <v-col cols="1">
                        <v-btn
                          icon="mdi-delete"
                          size="small"
                          class="mx-4"
                          @click="onPropertyDeleteClicked(logic, property)"
                        />
                      </v-col>
                    </v-row>
                  </v-card-title>
                  <v-card-text>
                    <v-row>
                      <v-col>
                        <v-text-field
                          v-model="property.semanticId"
                          :label="$t('RequirementLabels.PropertySemanticId')"
                        />
                      </v-col>
                      <v-col>
                        <v-text-field
                          v-model="property.value"
                          :label="$t('RequirementLabels.PropertyValue')"
                        />
                      </v-col>
                    </v-row>
                    <v-combobox
                      v-model="property.parentSubmodelsSemanticIds"
                      :label="$t('RequirementLabels.ParentSubmodelsSemanticIds')"
                      multiple
                    />
                  </v-card-text>
                </v-card>
                <v-row>
                  <v-col>
                    <v-btn
                      color="secondary"
                      @click="onNewPropertyClicked(logic)"
                    >
                      <v-icon>mdi-plus</v-icon>
                      {{ $t('buttons.AddProperty') }}
                    </v-btn>
                  </v-col>
                </v-row>
              </v-window-item>
            </v-window>
          </v-card-text>
        </base-material-card>
      </div>

      <v-row>
        <v-col>
          <v-btn
            color="secondary"
            @click="onNewRequirementClicked"
          >
            <v-icon>mdi-plus</v-icon>
            {{ $t('buttons.AddRequirement') }}
          </v-btn>
        </v-col>
      </v-row>

      <service-offering-version-dependencies-editor
        v-model="localVersion.dependencies"
        :service-offering-id="localVersion.serviceOfferingId"
        class="mt-6"
      />

      <!-- Navigation Buttons-->
      <v-card-actions>
        <v-btn
          variant="elevated"
          :color="$vuetify.theme.themes.light.colors.secondary"
          @click="$emit('step-canceled', stepNumber)"
        >
          {{ $t('buttons.Back') }}
        </v-btn>
        <v-spacer />
        <v-btn
          variant="elevated"
          :color="!meta.valid ? $vuetify.theme.themes.light.colors.disable : $vuetify.theme.themes.light.colors.secondary"
          @click="!meta.valid ? validate() : handleSubmit(emitStepCompleted)"
        >
          <div v-if="editMode">
            {{ $t('buttons.Update') }}
          </div>
          <div v-else>
            {{ $t('buttons.Create') }}
          </div>
        </v-btn>
      </v-card-actions>
    </ValidationForm>
  </div>
</template>

<script>
import serviceOfferingVersionStepMixin
  from '@/components/service_offerings/wizard_service_offering_version/serviceOfferingVersionStepMixin'
import 'vue-json-pretty/lib/styles.css'
import {Form as ValidationForm} from "vee-validate";
import ServiceOfferingVersionDependenciesEditor
  from "@/components/service_offerings/bill_of_materials/ServiceOfferingVersionDependenciesEditor.vue";

export default {
  name: 'ServiceOfferingVersionWizardStep4Requirements',
  components: {ValidationForm, ServiceOfferingVersionDependenciesEditor},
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
        id: this.localVersion.serviceRequirements.length,
        name: 'NewRequirement' + (this.localVersion.serviceRequirements.length + 1),
        logics: [],
        activeLogic: null
      })
    },
    onNewLogicClicked(requirement) {
      const newId = requirement.logics.length
      requirement.logics.push({
        id: newId,
        type: 'ANY',
        properties: [],
      })
      requirement.activeLogic = newId
    },
    onNewPropertyClicked(logic) {
      logic.properties.push({
        id: logic.properties.length,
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
      console.log(this.localVersion.serviceRequirements)
      this.emitVersionUpdate()
      this.$emit('step-completed', this.stepNumber)
    },

  }
}
</script>
