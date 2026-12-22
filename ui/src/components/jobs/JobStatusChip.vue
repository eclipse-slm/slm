<template>
  <base-status-chip
    :tone="jobStatusTone(status)"
    :icon="jobStatusIcon(status)"
    :live="status === 'RUNNING'"
    :text="$t(`jobs.status.${status || 'unknown'}`)"
  />
</template>

<script setup lang="ts">
import {jobStatusIcon, jobStatusTone} from "@/utils/jobStatus";

defineProps<{ status?: string | null }>();
</script>
