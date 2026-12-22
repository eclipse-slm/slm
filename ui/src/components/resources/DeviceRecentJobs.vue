<template>
  <v-card>
    <header class="slm-card__heading">
      <h2>{{ $t('devices.recentJobs') }}</h2>
      <v-spacer />
      <v-btn to="/jobs">
        {{ $t('devices.allJobs') }}
      </v-btn>
    </header>
    <v-list v-if="jobs.length">
      <v-list-item
        v-for="job in jobs"
        :key="job.id"
        :to="`/jobs/${job.id}`"
        :title="job.serviceName || job.playbook"
        :subtitle="formatDateTime(job.createdAt)"
      >
        <template #append>
          <JobStatusChip :status="job.status" />
        </template>
      </v-list-item>
    </v-list>
    <p
      v-else
      class="pa-5 text-muted"
    >
      {{ $t('devices.noJobs') }}
    </p>
  </v-card>
</template>

<script setup lang="ts">
import {computed} from 'vue';
import JobStatusChip from '@/components/jobs/JobStatusChip.vue';
import {useJobsStore} from '@/stores/jobsStore';
import {formatDateTime} from '@/utils/dateUtils';

const props = defineProps<{resourceId: string}>();
const jobsStore = useJobsStore();
const jobs = computed(() => jobsStore.jobs.filter(({resourceIds}) => resourceIds?.includes(props.resourceId)).slice(0, 5));
void jobsStore.updateStore();
</script>
