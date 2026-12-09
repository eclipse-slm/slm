<template>
  <v-btn
    class="ma-1"
    size="small"
    :color="colorRef"
    @click="event => $emit('click', event)"
  >
    <v-icon>
      {{ iconRef }}
    </v-icon>
  </v-btn>
</template>

<script setup>

import {ActionButtonType} from "@/components/base/ActionButtonType";
import {computed} from "vue";

defineEmits(['click'])

const props = defineProps({
  type: {
    type: String,
    required: true,
    validator(value) {
      return Object.values(ActionButtonType).includes(value);
    },
  },
  color: {
    type: String,
    default: "",
    required: false
  },
  icon: {
    type: String,
    default: "",
    required: false
  }
})

// Computed, so that a button reused for another state (e.g. a table row after a reload) shows the current icon
const iconRef = computed(() => {
  switch (props.type) {
    case ActionButtonType.DELETE:
      return "mdi-delete";
    case ActionButtonType.EDIT:
      return "mdi-pencil";
    case ActionButtonType.CUSTOM:
      return props.icon;
    default:
      console.log("Unknown action button type: " + props.type);
      return undefined;
  }
});

const colorRef = computed(() => {
  switch (props.type) {
    case ActionButtonType.DELETE:
      return "error";
    case ActionButtonType.EDIT:
      return "info";
    case ActionButtonType.CUSTOM:
      return props.color;
    default:
      return undefined;
  }
});
</script>
