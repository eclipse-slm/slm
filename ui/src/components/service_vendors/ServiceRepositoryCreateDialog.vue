<template>
  <v-dialog
    :model-value="show"
    width="480"
    @update:model-value="$emit('canceled')"
  >
    <ValidationForm @submit="$emit('confirmed', {...repository, id: repository.id || null})">
      <v-card>
        <v-toolbar :title="$t('catalog.vendors.addRepository')" />
        <v-card-text>
          <Field
            v-slot="{ field, errors }"
            v-model="repository.address"
            name="address"
            :rules="required"
          >
            <v-text-field
              v-bind="field"
              :label="$t('catalog.vendors.address')"
              class="mb-1"
              :error-messages="errors"
              :model-value="repository.address"
              placeholder="registry.example.org"
            />
          </Field>
          <Field
            v-slot="{ field, errors }"
            v-model="repository.username"
            name="username"
            :rules="required"
          >
            <v-text-field
              v-bind="field"
              :label="$t('catalog.wizard.username')"
              class="mb-1"
              :error-messages="errors"
              :model-value="repository.username"
              autocomplete="off"
            />
          </Field>
          <Field
            v-slot="{ field, errors }"
            v-model="repository.password"
            name="password"
            :rules="required"
          >
            <v-text-field
              v-bind="field"
              :label="$t('catalog.wizard.password')"
              class="mb-1"
              :error-messages="errors"
              :model-value="repository.password"
              autocomplete="new-password"
              :append-inner-icon="showPassword ? 'mdi-eye' : 'mdi-eye-off'"
              :type="showPassword ? 'text' : 'password'"
              @click:append-inner="showPassword = !showPassword"
            />
          </Field>
          <Field
            v-slot="{ field, errors }"
            v-model="repository.id"
            name="id"
            :rules="uuid"
          >
            <v-text-field
              v-bind="field"
              :label="$t('catalog.vendors.repositoryId')"
              class="mb-1"
              :error-messages="errors"
              :model-value="repository.id"
              :hint="$t('catalog.vendors.repositoryIdHint')"
              persistent-hint
            />
          </Field>
        </v-card-text>
        <v-card-actions class="px-6 pb-5">
          <v-spacer />
          <v-btn @click="$emit('canceled')">
            {{ $t('buttons.Cancel') }}
          </v-btn>
          <v-btn
            color="primary"
            variant="flat"
            type="submit"
          >
            {{ $t('catalog.create') }}
          </v-btn>
        </v-card-actions>
      </v-card>
    </ValidationForm>
  </v-dialog>
</template>

<script>
import {Field, Form as ValidationForm} from "vee-validate";
import {required} from "@/components/service_offerings/validation";

const emptyRepository = () => ({
  id: null,
  address: null,
  username: null,
  password: null,
  type: 'DOCKER_REGISTRY',
})

/** Access to a private registry; at the moment only Docker registries. */
export default {
  name: 'ServiceRepositoryCreateDialog',
  components: {Field, ValidationForm},
  props: {
    show: {
      type: Boolean,
      default: false
    },
  },
  emits: ['canceled', 'confirmed'],
  setup () {
    return {required}
  },
  data () {
    return {
      showPassword: false,
      repository: emptyRepository(),
    }
  },
  watch: {
    // The input stays while the request runs or if it failed
    show (show) {
      if (show) {
        this.repository = emptyRepository()
        this.showPassword = false
      }
    },
  },
  methods: {
    uuid (value) {
      return !value || /^[0-9A-F]{8}-[0-9A-F]{4}-4[0-9A-F]{3}-[89AB][0-9A-F]{3}-[0-9A-F]{12}$/i.test(value)
        || this.$t('catalog.validation.uuid')
    },
  },
}
</script>
