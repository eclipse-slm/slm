<template>
  <v-tooltip
    :text="tooltip"
    :disabled="tooltip === ''"
    :open-delay="tooltipDelay"
  >
    <template #activator="{ props: activatorProps }">
      <div v-bind="activatorProps">
        <div class="text-grey mb-0 text-body-small">
          {{ label }}
        </div>
        <div>
          {{ text }}
        </div>
      </div>
    </template>
  </v-tooltip>
</template>

<script setup lang="ts">
defineProps({
  label: {
    type: String,
    required: true,
  },
  text: {
    type: String,
    required: true,
  },
  tooltip: {
    type: String,
    default: "",
    required: false
  },
  tooltipDelay: {
    type: Number,
    default: 0,
    required: false
}
});
</script>