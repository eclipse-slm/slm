<template>
  <v-dialog
    :model-value="modelValue"
    max-width="560"
    @update:model-value="emit('update:modelValue', $event)"
  >
    <v-card>
      <v-card-title>{{ title }}</v-card-title>
      <v-card-text>
        <div
          v-if="text"
          class="mb-4"
        >
          {{ text }}
        </div>
        <v-textarea
          v-model="reason"
          :label="t(`${prefix}.reason`)"
          rows="2"
          auto-grow
          autofocus
        />
        <v-alert
          v-if="errorMessage"
          type="error"
        >
          {{ errorMessage }}
        </v-alert>
      </v-card-text>
      <v-card-actions>
        <base-blocked-hint
          class="px-4"
          :show="reasonRequired && reason.trim() === ''"
        />
        <v-btn
          variant="text"
          @click="emit('update:modelValue', false)"
        >
          {{ t(`${prefix}.cancel`) }}
        </v-btn>
        <v-btn
          :color="confirmColor ?? 'primary'"
          variant="flat"
          :loading="busy"
          :disabled="reasonRequired && reason.trim() === ''"
          @click="emit('confirm', reason.trim())"
        >
          {{ confirmText }}
        </v-btn>
      </v-card-actions>
    </v-card>
  </v-dialog>
</template>

<script setup lang="ts">
import {ref, watch} from "vue";
import {useI18n} from "vue-i18n";

const props = defineProps<{
    modelValue: boolean,
    title: string,
    text?: string,
    confirmText: string,
    confirmColor?: string,
    reasonRequired?: boolean,
    busy?: boolean,
    errorMessage?: string,
}>();
const emit = defineEmits<{
    (e: 'update:modelValue', value: boolean): void,
    (e: 'confirm', reason: string): void,
}>();

const {t} = useI18n();
const prefix = 'drawer.section.services.autonomyPolicies';
const reason = ref('');

watch(() => props.modelValue, open => {
    if (open) reason.value = '';
});
</script>
