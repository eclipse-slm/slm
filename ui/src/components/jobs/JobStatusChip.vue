<template>
  <v-chip
    :color="jobStatusColor(status)"
    size="small"
    variant="flat"
    :prepend-icon="jobStatusIcon(status)"
  >
    {{ jobStatusLabel(status) }}
  </v-chip>
</template>

<script setup lang="ts">
import {jobStatusColor, jobStatusIcon, jobStatusLabel} from "@/utils/jobStatus";

defineProps<{ status?: string | null }>();
</script>
