<template>
  <jobs-overview />
</template>

<script setup lang="ts">
import JobsOverview from '@/components/jobs/JobsOverview.vue';
import {useJobsStore} from '@/stores/jobsStore';

useJobsStore().updateStore();
</script>
