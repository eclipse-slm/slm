<template>
  <v-alert
    v-if="warnings.length > 0"
    class="mt-4"
    type="warning"
    density="compact"
    :title="$t('services.dependencies')"
  >
    <div
      v-for="warning in warnings"
      :key="warning"
    >
      {{ warning }}
    </div>
  </v-alert>
</template>

<script setup lang="ts">
/** Messages of the dependency check between service offerings; the change is still allowed. */
defineProps<{ warnings: string[] }>();
</script>
