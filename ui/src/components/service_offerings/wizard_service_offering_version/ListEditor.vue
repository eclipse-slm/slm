<template>
  <section class="slm-list-editor">
    <header>
      <h3>{{ title }}</h3>
      <v-btn
        v-if="addable"
        size="small"
        prepend-icon="mdi-plus"
        @click="$emit('update:modelValue', [...modelValue, newRow()])"
      >
        {{ $t('catalog.wizard.add') }}
      </v-btn>
    </header>
    <p
      v-if="modelValue.length === 0"
      class="text-muted mb-0"
    >
      {{ $t('catalog.wizard.noEntries') }}
    </p>
    <v-table
      v-else
      class="slm-stack"
    >
      <thead>
        <tr>
          <th
            v-for="column in columns"
            :key="column.key"
          >
            {{ column.title }}
          </th>
          <slot name="head" />
          <th>{{ $t('catalog.wizard.serviceOption') }}</th>
          <th v-if="editable" />
        </tr>
      </thead>
      <tbody>
        <tr
          v-for="row in modelValue"
          :key="rowKey(row)"
        >
          <td
            v-for="column in columns"
            :key="column.key"
            :data-label="column.title"
          >
            <Field
              v-if="editable"
              v-slot="{ field, errors }"
              v-model="row[column.key]"
              :name="`${rowKey(row)}-${column.key}`"
              :rules="column.rule"
            >
              <v-text-field
                v-bind="field"
                :placeholder="column.placeholder"
                :aria-label="column.title"
                density="compact"
                hide-details="auto"
                :error-messages="errors"
                :model-value="row[column.key]"
              />
            </Field>
            <span
              v-else
              class="mono"
            >{{ row[column.key] }}<template v-if="column.key === 'key' && row.serviceName"> ({{ row.serviceName }})</template></span>
          </td>
          <slot
            name="cells"
            :row="row"
          />
          <td :data-label="$t('catalog.wizard.serviceOption')">
            <v-checkbox-btn
              v-model="row.isServiceOption"
              class="d-inline-flex flex-grow-0"
              color="secondary"
              :aria-label="$t('catalog.wizard.serviceOption')"
            />
          </td>
          <td
            v-if="editable"
            class="text-right"
          >
            <v-btn
              icon="mdi-delete-outline"
              variant="text"
              size="small"
              :aria-label="$t('catalog.delete')"
              @click="$emit('update:modelValue', removeRow(modelValue, row))"
            />
          </td>
        </tr>
      </tbody>
    </v-table>
  </section>
</template>

<script setup lang="ts">
/** Table of entries of a deployment definition. An entry marked as service option can be set by whoever orders. */
import {Field} from 'vee-validate';
import {createRowKeyGenerator, removeRow} from './listEditors';

type Row = Record<string, any>; // eslint-disable-line @typescript-eslint/no-explicit-any

const props = defineProps<{
  modelValue: Row[];
  /** Distinguishes the fields of this list from those of the others */
  name: string;
  title: string;
  columns: {key: string, title: string, placeholder?: string, rule?: (value: unknown) => unknown}[];
  newRow: () => Row;
  editable?: boolean;
  addable?: boolean;
}>();

defineEmits<{'update:modelValue': [rows: Row[]]}>();

const rowKey = createRowKeyGenerator(props.name);
</script>

<style lang="scss">
.slm-list-editor {
  margin-top: 22px;

  header { display: flex; gap: 12px; align-items: center; margin-bottom: 6px; }
  h3 { flex: 1; margin: 0; font-size: 15px; font-weight: 600; color: rgb(var(--v-theme-heading)); }
  .v-table .v-input { min-width: 130px; padding: 6px 0; }
  td { overflow-wrap: anywhere; }
}
</style>
