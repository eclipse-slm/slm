<template>
  <v-container
    id="dashboard"
    fluid
    tag="section"
  >
    <v-row>
      <v-col
        cols="12"
        sm="6"
        lg="3"
      >
        <base-material-stats-card
          color="primary"
          icon="mdi-desktop-classic"
          title="Resources"
          :value="resources.length.toString()"
          @click.native="onResourcesCardClicked"
        />
      </v-col>

      <v-col
        cols="12"
        sm="6"
        lg="3"
      >
        <base-material-stats-card
          color="error"
          icon="mdi-server"
          title="Cluster"
          :value="clusters.length.toString()"
          @click.native="onResourcesCardClicked"
        />
      </v-col>

      <!--      <v-col
        cols="12"
        sm="6"
        lg="3"
      >
        <base-material-stats-card
          color="green"
          icon="mdi-account-hard-hat"
          title="Jobs"
          :value="jobs.length.toString()"
          @click.native="onResourcesCardClicked"
        />
      </v-col>-->

      <v-col
        cols="12"
        sm="6"
        lg="3"
      >
        <base-material-stats-card
          color="secondary"
          icon="mdi-offer"
          title="Service Offerings"
          :value="serviceOfferings.length.toString()"
          @click.native="onServicesCardClicked"
        />
      </v-col>

      <v-col
        cols="12"
        sm="6"
        lg="3"
      >
        <base-material-stats-card
          color="warn"
          icon="mdi-apps"
          title="Services"
          :value="services.length.toString()"
          @click.native="onServicesCardClicked"
        />
      </v-col>
    </v-row>
    <v-row>
      <v-col
        cols="12"
        lg="8"
      >
        <base-material-card>
          <template #heading>
            <v-container
              fluid
              class="ma-0 pa-0"
            >
              <v-row class="bg-info text-display-small font-weight-light">
                <v-col>
                  <v-icon
                    size="large"
                    class="ml-2 mr-4"
                    style="font-size: 36px;"
                    color="white"
                  >
                    mdi-run-fast
                  </v-icon>
                  <span style="color: white">
                    Latest {{ jobCount }} Jobs
                  </span>
                </v-col>
              </v-row>
            </v-container>
          </template>
          <v-spacer />

          <no-item-available-note
            v-if="!jobs.length"
            item="jobs"
          />

          <v-card-text v-else>
            <v-data-table
              id="jobsDashboardTable"
              v-model:sort-by="sortBy"
              :hide-default-footer="true"
              :footer-props="{'items-per-page-options':[jobCount]}"
              :headers="DataTableHeaders"
              item-key="id"
              :items="latestJobs"
              style="border-bottom:1px solid #E0E0E0"
            >
              <template #header.id="{ column }">
                <v-icon size="small">
                  mdi-pound
                </v-icon> {{ column.title }}
              </template>
              <template #header.name="{ column }">
                <v-icon size="small">
                  mdi-form-textbox
                </v-icon>
                {{ column.title }}
              </template>
              <template #header.startedAt="{ column }">
                <v-icon size="small">
                  mdi-clock-start
                </v-icon> {{ column.title }}
              </template>
              <template #header.finishedAt="{ column }">
                <v-icon size="small">
                  mdi-clock-end
                </v-icon> {{ column.title }}
              </template>
              <template #header.duration="{ column }">
                <v-icon size="small">
                  mdi-alarm
                </v-icon> {{ column.title }}
              </template>
              <template #header.status="{ column }">
                <v-icon size="small">
                  mdi-list-status
                </v-icon> {{ column.title }}
              </template>

              <template #item.id="{item}">
                <router-link :to="`/jobs/${item.id}`">
                  {{ item.id.substring(0, 8) }}
                </router-link>
              </template>

              <template #item.startedAt="{item}">
                {{ getFormattedDate(item.startedAt) }}
              </template>

              <template #item.finishedAt="{item}">
                {{ getFormattedDate(item.finishedAt) }}
              </template>

              <template #item.duration="{item}">
                {{ formatDuration(jobDurationMs(item)) }}
              </template>

              <template #item.status="{item}">
                <job-status-chip :status="item.status" />
              </template>
            </v-data-table>
            <v-card-subtitle>Total Job Count: {{ jobs.length }}</v-card-subtitle>
          </v-card-text>
        </base-material-card>
      </v-col>
      <v-col
        cols="12"
        lg="4"
      >
        <dashboard-resource-statistics />
      </v-col>
    </v-row>
  </v-container>
</template>

<script>

import NoItemAvailableNote from "@/components/base/NoItemAvailableNote.vue";
import DashboardResourceStatistics from "@/components/dashboard/DashboardResourceStatistics.vue";
import {useServiceOfferingsStore} from "@/stores/serviceOfferingsStore";
import {useServiceInstancesStore} from "@/stores/serviceInstancesStore";
import {useResourceClustersStore} from "@/stores/resourceClustersStore";
import {useUserStore} from "@/stores/userStore";
import {useJobsStore} from "@/stores/jobsStore";
import JobStatusChip from "@/components/jobs/JobStatusChip.vue";
import {formatDuration, jobDurationMs} from "@/utils/jobStatus";
import {useResourceDevicesStore} from "@/stores/resourceDevicesStore";

export default {
    name: 'DashboardDashboard',
    components: {
      DashboardResourceStatistics,
      NoItemAvailableNote,
      JobStatusChip,
    },

    setup(){
      const serviceOfferingsStore = useServiceOfferingsStore();
      const serviceInstancesStore = useServiceInstancesStore();
      const resourceClustersStore = useResourceClustersStore();
      const userStore = useUserStore();
      const jobsStore = useJobsStore();
      const resourceDevicesStore = useResourceDevicesStore();
      return {serviceInstancesStore, serviceOfferingsStore, resourceClustersStore, userStore, jobsStore, resourceDevicesStore, formatDuration, jobDurationMs};
    },

    data () {
      return {
        sortBy: [{key: 'startedAt', order: 'desc'}],
        sortDesc: true,
        jobCount: 5,
        dataCompletedTasksChart: {
          data: {
            labels: ['12am', '3pm', '6pm', '9pm', '12pm', '3am', '6am', '9am'],
            series: [
              [230, 750, 450, 300, 280, 240, 200, 190],
            ],
          },
          options: {
            // lineSmooth: this.$chartist.Interpolation.cardinal({
            //   tension: 0,
            // }),
            low: 0,
            high: 1000,
            chartPadding: {
              top: 0,
              right: 0,
              bottom: 0,
              left: 0,
            },
          },
        },
        headers: [
          {
            sortable: false,
            title: 'ID',
            value: 'id',
          },
          {
            sortable: false,
            title: 'Name',
            value: 'name',
          },
          {
            sortable: false,
            title: 'Salary',
            value: 'salary',
            align: 'right',
          },
          {
            sortable: false,
            title: 'Country',
            value: 'country',
            align: 'right',
          },
          {
            sortable: false,
            title: 'City',
            value: 'city',
            align: 'right',
          },
        ],
        tabs: 0,
      }
    },
    computed: {
      userGroups() {
        return this.userStore.userGroups
      },
      resources() {
        return this.resourceDevicesStore.resources
      },
      clusters() {
        return this.resourceClustersStore.clusters;
      },
      services() {
        return this.serviceInstancesStore.services
      },
      serviceOfferings() {
        return this.serviceOfferingsStore.serviceOfferings
      },
      jobs() {
        return this.jobsStore.jobs
      },
      latestJobs() {
        return this.jobsStore.jobs.slice(0, this.jobCount)
      },

      DataTableHeaders () {
        return [
          { title: 'ID', key: 'id', sortable: true },
          { title: 'Name', key: 'name', value: item => item.serviceName || item.playbook, sortable: true },
          { title: 'Started at', key: 'startedAt', sortable: true },
          { title: 'Finished at', key: 'finishedAt', sortable: true },
          { title: 'Duration', key: 'duration', sortable: false },
          { title: 'Status', key: 'status', sortable: true },
        ]
      },
    },

    mounted () {
      this.resourceDevicesStore.updateStore()
      this.resourceClustersStore.updateStore()
      this.serviceOfferingsStore.updateStore();
      this.serviceInstancesStore.updateStore();
    },

    methods: {
      complete (index) {
        this.list[index] = !this.list[index]
      },
      onResourcesCardClicked () {
        this.$router.push({ path: '/resources' })
      },
      onServicesCardClicked () {
        this.$router.push({ path: '/services/instances' })
      },
      getFormattedDate (time) {
        const options = { weekday: 'short', year: 'numeric', month: 'long', day: 'numeric', hour: '2-digit', minute: '2-digit', second: '2-digit' }
        const location = 'de-DE'

        if (time !== null) {
          return new Date(time).toLocaleDateString(location, options)
        } else {
          return ''
        }
      },
      getFormattedTime (time) {
        const seconds = parseInt((time / 1000) % 60)
        const minutes = parseInt((time / (1000 * 60)) % 60)
        return (minutes > 0) ? `${minutes}m ${seconds}s` : `${seconds}s`
      },
    },
  }
</script>
