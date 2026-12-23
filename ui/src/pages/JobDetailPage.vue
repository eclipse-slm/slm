<template>
  <job-detail :job-id="String($route.params.id)" />
</template>

<script setup lang="ts">
import JobDetail from '@/components/jobs/JobDetail.vue'
</script>
