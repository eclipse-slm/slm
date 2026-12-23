<template>
  <ValidationForm
    v-slot="{ handleSubmit }"
    @submit="() => {}"
  >
    <base-empty-state
      v-if="localVersion.serviceOptionCategories.length === 0"
      icon="mdi-tune"
      :title="$t('catalog.wizard.noOptions')"
      :text="$t('catalog.wizard.noOptionsText')"
    />
    <p
      v-else
      class="text-muted"
    >
      {{ $t('catalog.wizard.optionsHint') }}
    </p>
    <base-material-card
      v-for="(serviceOptionCategory, index) in localVersion.serviceOptionCategories"
      :key="serviceOptionCategory.id"
    >
      <template #heading>
        <v-text-field
          v-model="serviceOptionCategory.name"
          :label="$t('catalog.wizard.optionCategory')"
          density="compact"
          hide-details
          class="slm-narrow"
        />
      </template>
      <template #after-heading>
        <div>
          <v-btn
            icon="mdi-arrow-up"
            variant="text"
            size="small"
            :disabled="index === 0"
            :aria-label="$t('catalog.wizard.moveUp')"
            @click="onMoveServiceOptionCategoryUpClicked(serviceOptionCategory.id)"
          />
          <v-btn
            icon="mdi-arrow-down"
            variant="text"
            size="small"
            :disabled="index === localVersion.serviceOptionCategories.length - 1"
            :aria-label="$t('catalog.wizard.moveDown')"
            @click="onMoveServiceOptionCategoryDownClicked(serviceOptionCategory.id)"
          />
          <v-btn
            icon="mdi-delete-outline"
            variant="text"
            size="small"
            :aria-label="$t('catalog.delete')"
            @click="onServiceOptionCategoryDeleteClicked(serviceOptionCategory.id)"
          />
        </div>
      </template>
      <service-options-definition-table :service-option-category="serviceOptionCategory" />
    </base-material-card>

    <v-btn
      v-if="localVersion.serviceOptionCategories.length > 0"
      class="mt-4"
      prepend-icon="mdi-plus"
      @click="onNewServiceOptionCategoryClicked"
    >
      {{ $t('catalog.wizard.addCategory') }}
    </v-btn>

    <wizard-actions
      :back="$t('buttons.Back')"
      :next="$t('catalog.next')"
      @back="$emit('step-canceled', stepNumber)"
      @next="handleSubmit(emitStepCompleted)"
    />
  </ValidationForm>
</template>

<script>
import serviceOfferingVersionStepMixin
  from '@/components/service_offerings/wizard_service_offering_version/serviceOfferingVersionStepMixin'
import serviceOptionsDefinitionTable
  from "@/components/service_offerings/wizard_service_offering_version/serviceOptions/serviceOptionsDefinitionTable";
import WizardActions from "@/components/service_offerings/wizard/WizardActions.vue";
import {Form as ValidationForm} from "vee-validate";

export default {
  name: "ServiceOfferingVersionWizardStep3ServiceOptions",
  components: {
    serviceOptionsDefinitionTable,
    ValidationForm,
    WizardActions
  },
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
      stepNumber: 3,
    };
  },
  methods: {
    onNewServiceOptionCategoryClicked() {
      this.localVersion.serviceOptionCategories.push({
        id: Math.max(0, ...this.localVersion.serviceOptionCategories.map(category => Number(category.id) || 0)) + 1,
        name: this.$t('catalog.wizard.newCategory'),
        serviceOptions: [],
      });
    },
    onServiceOptionCategoryDeleteClicked(serviceOptionCategoryId) {
      const clickedCategoryIndex =
        this.localVersion.serviceOptionCategories.findIndex(
          (item) => item.id === serviceOptionCategoryId
        );
      if (
        this.localVersion.serviceOptionCategories[
          clickedCategoryIndex
        ].serviceOptions?.length === 0
      ) {
        this.localVersion.serviceOptionCategories.splice(
          clickedCategoryIndex,
          1
        );
      } else {
        this.$toast.warning(
          this.$t('catalog.wizard.categoryNotEmpty')
        );
      }
    },
    onMoveServiceOptionCategoryUpClicked(serviceOptionCategoryId) {
      const clickedCategoryIndex =
        this.localVersion.serviceOptionCategories.findIndex(
          (item) => item.id === serviceOptionCategoryId
        );
      if (clickedCategoryIndex > 0) {
        this.swap(
          this.localVersion.serviceOptionCategories,
          clickedCategoryIndex,
          clickedCategoryIndex - 1
        );
        this.$forceUpdate();
      }
    },
    onMoveServiceOptionCategoryDownClicked(serviceOptionCategoryId) {
      const clickedCategoryIndex =
        this.localVersion.serviceOptionCategories.findIndex(
          (item) => item.id === serviceOptionCategoryId
        );
      if (
        clickedCategoryIndex <
        this.localVersion.serviceOptionCategories.length - 1
      ) {
        this.swap(
          this.localVersion.serviceOptionCategories,
          clickedCategoryIndex,
          clickedCategoryIndex + 1
        );
        this.$forceUpdate();
      }
    },
    swap(input, indexA, indexB) {
      const temp = input[indexA];

      input[indexA] = input[indexB];
      input[indexB] = temp;
    },
    emitStepCompleted() {
      this.emitVersionUpdate()
      this.$emit("step-completed", this.stepNumber);
    },
  },
};
</script>
