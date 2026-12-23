<template>
  <ValidationForm @submit="$emit('step-completed', stepNumber)">
    <div class="slm-two">
      <base-material-card>
        <Field
          v-for="name in ['name', 'serviceCategoryId', 'shortDescription', 'description']"
          :key="name"
          v-slot="{ field, errors }"
          :model-value="newServiceOffering[name]"
          :name="name"
          :rules="required"
          @update:model-value="updateServiceOffering(name, $event)"
        >
          <v-select
            v-if="name === 'serviceCategoryId'"
            v-bind="field"
            :items="serviceOfferingsStore.serviceOfferingCategories"
            item-title="name"
            item-value="id"
            :label="$t('catalog.category')"
            class="mb-2"
            :error-messages="errors"
            :model-value="newServiceOffering.serviceCategoryId"
          />
          <component
            :is="name === 'description' ? 'v-textarea' : 'v-text-field'"
            v-else
            :id="IDS[name]"
            v-bind="field"
            :label="$t(`catalog.wizard.${name}`)"
            :hint="name === 'shortDescription' ? $t('catalog.wizard.shortDescriptionHint') : undefined"
            rows="4"
            auto-grow
            class="mb-2"
            :error-messages="errors"
            :model-value="newServiceOffering[name]"
          />
        </Field>

        <v-file-input
          id="coverImageInput"
          v-model="uploadedServiceOfferingImage"
          accept="image/*"
          prepend-icon=""
          prepend-inner-icon="mdi-image-outline"
          :label="$t('catalog.wizard.coverImage')"
          @update:model-value="loadServiceOfferingImage"
        />
      </base-material-card>

      <div>
        <p class="text-muted mb-2">
          {{ $t('catalog.wizard.preview') }}
        </p>
        <service-offering-card-grid
          :service-offering="newServiceOffering"
          passive
          create-or-edit-mode
        />
      </div>
    </div>

    <wizard-actions
      submit
      :back="$t('buttons.Cancel')"
      :next="$t(editMode ? 'catalog.save' : 'catalog.create')"
      @back="$emit('step-canceled', stepNumber)"
    />
  </ValidationForm>
</template>

<script>
import {VTextField, VTextarea} from "vuetify/components";
import {Field, Form as ValidationForm} from "vee-validate";
import ServiceOfferingCardGrid from "@/components/service_offerings/ServiceOfferingCardGrid.vue";
import {required} from "@/components/service_offerings/validation";
import WizardActions from "@/components/service_offerings/wizard/WizardActions.vue";
import {useServiceOfferingsStore} from "@/stores/serviceOfferingsStore";

export default {
  name: "ServiceOfferingWizardManualStep1Common",
  components: { ServiceOfferingCardGrid, WizardActions, Field, ValidationForm, VTextField, VTextarea },
  props: {
    editMode: {
      type: Boolean,
      default: false
    },
    newServiceOffering: {
      type: Object,
      default: null
    }
  },
  emits: ["step-canceled", "step-completed", "update:newServiceOffering"],
  setup(){
    return {
      required,
      serviceOfferingsStore: useServiceOfferingsStore(),
      IDS: {name: 'serviceNameInput', shortDescription: 'shortDescriptionInput', description: 'descriptionInput'},
    }
  },
  data() {
    return {
      stepNumber: 1,
      uploadedServiceOfferingImage: null,
    };
  },
  methods: {
    updateServiceOffering(key, value) {
      this.$emit("update:newServiceOffering", { ...this.newServiceOffering, [key]: value });
    },
    loadServiceOfferingImage() {
      if (!this.uploadedServiceOfferingImage) {
        return;
      }
      const reader = new FileReader();
      reader.onload = () => this.updateServiceOffering("coverImage", reader.result);
      reader.readAsDataURL(this.uploadedServiceOfferingImage);
    },
  },
};
</script>
