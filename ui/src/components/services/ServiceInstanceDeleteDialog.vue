<script setup lang="ts">
import ConfirmDialog from "@/components/base/ConfirmDialog.vue";

const props = defineProps({
  service: {
    type: Object,
    default: null
  },
  show: {
    type: Boolean,
    default: false
  },
  // dependent service instances the undeployment would break (messages of the dependency check)
  dependencyWarnings: {
    type: Array,
    default: () => []
  }
})

const emit = defineEmits(['confirmed', 'canceled'])
</script>

<template>
  <ConfirmDialog
    :show="props.show"
    title="Delete Service Instance"
    confirm-button-label="Delete"
    :text="`Do you want to delete the service instance '${props.service?.id}'?`"
    :attention="true"
    @confirmed="emit('confirmed')"
    @canceled="emit('canceled')"
  >
    <template
      v-if="props.dependencyWarnings.length > 0"
      #content
    >
      Do you want to delete the service instance '{{ props.service?.id }}'?
      <v-alert
        class="mt-4"
        type="warning"
        variant="tonal"
        density="compact"
        title="Dependencies between service offerings"
      >
        <div
          v-for="warning in props.dependencyWarnings"
          :key="warning"
        >
          {{ warning }}
        </div>
      </v-alert>
    </template>
  </ConfirmDialog>
</template>