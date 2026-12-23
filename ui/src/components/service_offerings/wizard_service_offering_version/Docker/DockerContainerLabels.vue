<template>
  <div>
    <v-row>
      <v-col cols="3">
        <v-list-subheader>
          Labels
        </v-list-subheader>
      </v-col>

      <v-col cols="9">
        <v-btn
          class="noTextTransform"
          color="secondary"
          @click="addLabel"
        >
          <v-icon
            density="compact"
            size="small"
            class="mr-2"
          >
            mdi-plus-circle
          </v-icon>
          Label
        </v-btn>
      </v-col>
    </v-row>

    <v-row>
      <v-col cols="12">
        <v-data-table
          v-if="labels.length > 0"
          :headers="tableHeaders"
          :items="labels"
          :item-value="rowKey"
          :hide-default-footer="labels.length < 5"
          class="elevation-1"
          disable-sort
          :footer-props="{
            'items-per-page-options': [5, 10, 20, -1],
          }"
        >
          <template #item.name="{ item }">
            <Field
              v-slot="{ field, errors }"
              v-model="item.name"
              :name="`${rowKey(item)}-name`"
              label="Label"
              :rules="required_string"
            >
              <v-text-field
                v-if="editable"
                v-bind="field"
                placeholder="Name of label"
                :error-messages="errors"
                :model-value="item.name"
              />
              <div
                v-else
              >
                {{ item.name }}
              </div>
            </Field>
          </template>

          <template #item.value="{ item }">
            <Field
              v-slot="{ field, errors }"
              v-model="item.value"
              :name="`${rowKey(item)}-value`"
              label="Value"
              :rules="required_string"
            >
              <v-text-field
                v-if="editable"
                v-bind="field"
                placeholder="Value of label"
                :error-messages="errors"
                :model-value="item.value"
              />
              <div
                v-else
              >
                {{ item.value }}
              </div>
            </Field>
          </template>

          <template #item.isServiceOption="{ item }">
            <v-checkbox
              v-model="item.isServiceOption"
            />
          </template>

          <template #item.actions="{ item }">
            <v-btn
              color="error"
              :disabled="!editable"
              @click="removeLabel(item)"
            >
              <v-icon>
                mdi-delete
              </v-icon>
            </v-btn>
          </template>
        </v-data-table>
      </v-col>
    </v-row>
  </div>
</template>

<script>
import {Field} from "vee-validate";
import * as yup from "yup";
import {
  createRowKeyGenerator,
  removeRow
} from '@/components/service_offerings/wizard_service_offering_version/listEditors'


export default {
    name: 'DockerContainerLabels',
    components: {Field},
    props:{
      labels: {
        type: Array,
        default: () => []
      },
      editable: {
        type: Boolean,
        default: false
      },
    },
    emits: ['update:labels'],
    setup(){
      const required = yup.number().required()
      const required_string = yup.string().required()
      return {
        required, required_string,
        rowKey: createRowKeyGenerator('label'),
      }
    },
    data () {
      return {
        tableHeaders: [
          { title: 'Label', value: 'name' },
          { title: 'Value', value: 'value' },
          { title: 'Service Option', value: 'isServiceOption' },
          { title: 'Actions', value: 'actions' },
        ],
      }
    },
    methods: {
      addLabel () {
        this.$emit('update:labels', [...this.labels, {
          name: '',
          value: '',
          isServiceOption: false,
        }])
      },

      removeLabel (item) {
        this.$emit('update:labels', removeRow(this.labels, item))
      },
    },
  }
</script>
