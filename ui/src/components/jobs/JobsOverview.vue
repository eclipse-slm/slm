<template>
  <v-container fluid>
    <div
      v-if="apiStateLoading"
      class="text-center"
    >
      <v-progress-circular
        :size="70"
        :width="7"
        color="primary"
        indeterminate
      />
    </div>
    <div v-if="apiStateError">
      Error
    </div>

    <div v-if="apiStateLoaded">
      <base-material-card>
        <template #heading>
          <overview-heading text="Jobs" />
        </template>

        <v-select
          v-model="statusFilter"
          :items="statuses"
          label="Status"
          multiple
          chips
          clearable
          density="compact"
          class="mb-2"
        />

        <v-data-table
          v-if="filteredJobs.length > 0"
          id="jobsTable"
          v-model:sort-by="sortBy"
          :headers="DataTableHeaders"
          item-key="id"
          :items="filteredJobs"
          hover
          @click:row="(_event, row) => openJob(row.item.id)"
        >
          <template #item.id="{ item }">
            <router-link
              :to="`/jobs/${item.id}`"
              @click.stop
            >
              {{ item.id.substring(0, 8) }}
            </router-link>
          </template>

          <template #item.name="{ item }">
            {{ item.serviceName || item.playbook }}
          </template>

          <template #item.createdAt="{ item }">
            {{ formatJobDate(item.createdAt) }}
          </template>

          <template #item.finishedAt="{ item }">
            {{ formatJobDate(item.finishedAt) }}
          </template>

          <template #item.duration="{ item }">
            {{ formatDuration(jobDurationMs(item, now)) }}
          </template>

          <template #item.status="{ item }">
            <job-status-chip :status="item.status" />
          </template>
        </v-data-table>

        <no-item-available-note
          v-else
          item="jobs"
        />
      </base-material-card>
    </div>
  </v-container>
</template>

<script>

import OverviewHeading from "@/components/base/OverviewHeading.vue";
import NoItemAvailableNote from "@/components/base/NoItemAvailableNote.vue";
import JobStatusChip from "@/components/jobs/JobStatusChip.vue";
import {useJobsStore} from "@/stores/jobsStore";
import ApiState from "@/api/apiState";
import {JOB_STATUSES, formatDuration, formatJobDate, jobDurationMs} from "@/utils/jobStatus";

export default {
    name: 'JobsOverview',
    components: {
      OverviewHeading,
      NoItemAvailableNote,
      JobStatusChip,
    },
    setup(){
      const jobsStore = useJobsStore();
      return {jobsStore, formatJobDate, formatDuration, jobDurationMs}
    },
    data: function () {
      return {
        sortBy: [{key: 'createdAt', order: 'desc'}],
        statuses: JOB_STATUSES,
        statusFilter: [],
        now: Date.now(),
        ticker: null,
      }
    },
    computed: {
      apiStateJobs() {
        return this.jobsStore.apiState
      },
      apiStateLoaded () {
        return this.apiStateJobs === ApiState.LOADED || this.apiStateJobs === ApiState.UPDATING
      },
      apiStateLoading () {
        if (this.apiStateJobs === ApiState.INIT) {
          this.jobsStore.updateStore();
        }
        return this.apiStateJobs === ApiState.LOADING || this.apiStateJobs === ApiState.INIT
      },
      apiStateError () {
        return this.apiStateJobs === ApiState.ERROR
      },
      jobs () {
        return this.jobsStore.jobs
      },
      filteredJobs () {
        return this.statusFilter.length > 0
          ? this.jobs.filter(job => this.statusFilter.includes(job.status))
          : this.jobs
      },
      DataTableHeaders () {
        return [
          { title: 'ID', key: 'id', sortable: true },
          { title: 'Name', key: 'name', value: item => item.serviceName || item.playbook, sortable: true },
          { title: 'Created at', key: 'createdAt', sortable: true },
          { title: 'Finished at', key: 'finishedAt', sortable: true },
          { title: 'Duration', key: 'duration', sortable: false },
          { title: 'Status', key: 'status', sortable: true },
        ]
      },
    },
    mounted () {
      this.ticker = setInterval(() => { this.now = Date.now() }, 1000)
    },
    beforeUnmount () {
      clearInterval(this.ticker)
    },
    methods: {
      openJob (id) {
        this.$router.push({ path: `/jobs/${id}` })
      },
    }
  }
</script>
