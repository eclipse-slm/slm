<template>
  <div>
    <v-row>
      <v-col cols="3">
        <v-list-subheader>
          Volumes
        </v-list-subheader>
      </v-col>

      <v-col cols="9">
        <v-btn
          class="noTextTransform"
          color="secondary"
          @click="addVolume"
        >
          <v-icon
            density="compact"
            size="small"
            class="mr-2"
          >
            mdi-plus-circle
          </v-icon>
          Volume
        </v-btn>
      </v-col>
    </v-row>

    <v-row>
      <v-col cols="12">
        <v-data-table
          v-if="volumes.length > 0"
          :headers="tableHeaders"
          :items="volumes"
          :item-value="rowKey"
          class="elevation-1"
          :hide-default-footer="volumes.length < 5"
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
              label="Volume Name"
              :rules="required_alpha_dash"
            >
              <v-text-field
                v-if="editable"
                v-bind="field"
                placeholder="Name of volume"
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

          <template #item.containerPath="{ item }">
            <Field
              v-slot="{ field, errors }"
              v-model="item.containerPath"
              :name="`${rowKey(item)}-container-path`"
              label="Container Path"
              :rules="required"
            >
              <v-text-field
                v-if="editable"
                v-bind="field"
                placeholder="e.g. /path/in/container"
                :error-messages="errors"
                :model-value="item.containerPath"
              />
              <div
                v-else
              >
                {{ item.containerPath }}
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
              @click="removeVolume(item)"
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
import * as yup from 'yup';
import {
  createRowKeyGenerator,
  removeRow
} from '@/components/service_offerings/wizard_service_offering_version/listEditors'

export default {
    name: 'DockerContainerVolumeMappings',
    components: {Field},
    props: {
      volumes: {
        type: Array,
        default: () => []
      },
      editable: {
        type: Boolean,
        default: false
      },
    },
    emits: ['update:volumes'],
    setup(){
      const required_alpha_dash = yup.string().required().matches(new RegExp(".[a-zA-Z0-9_\/]"))
          .typeError("Only letters, numbers and slash are allowed (a-zA-Z0-9_\/)");
      const required = yup.string().required()
      return {
        required,required_alpha_dash,
        rowKey: createRowKeyGenerator('volume'),
      }
    },
    data () {
      return {
        tableHeaders: [
          { title: 'Volume Name', value: 'name' },
          { title: 'Container Path', value: 'containerPath' },
          { title: 'Service Option', value: 'isServiceOption' },
          { title: 'Actions', value: 'actions' },
        ],
      }
    },
    methods: {
      addVolume () {
        this.$emit('update:volumes', [...this.volumes, {
          name: '',
          containerPath: '',
        }])
      },

      removeVolume (item) {
        this.$emit('update:volumes', removeRow(this.volumes, item))
      },
    },
  }
</script>
