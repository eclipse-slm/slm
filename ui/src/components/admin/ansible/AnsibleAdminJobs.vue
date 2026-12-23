<template>
  <div id="ansible-admin-jobs">
    <v-row density="compact">
      <v-col
        cols="12"
        md="3"
      >
        <v-select
          v-model="filter.status"
          :items="JOB_STATUSES"
          :label="t('drawer.section.admin.ansible-service.jobs.filter.status')"
          clearable
          density="compact"
        />
      </v-col>
      <v-col
        cols="12"
        md="3"
      >
        <v-text-field
          v-model="filter.resourceId"
          :label="t('drawer.section.admin.ansible-service.jobs.filter.resourceId')"
          :rules="[resourceIdRule]"
          clearable
          density="compact"
        />
      </v-col>
      <v-col
        cols="12"
        md="3"
      >
        <v-text-field
          v-model="filter.user"
          :label="t('drawer.section.admin.ansible-service.jobs.filter.user')"
          clearable
          density="compact"
        />
      </v-col>
      <v-col
        cols="12"
        md="3"
      >
        <v-select
          v-model="filter.since"
          :items="sinceItems"
          :label="t('drawer.section.admin.ansible-service.jobs.filter.since')"
          density="compact"
        />
      </v-col>
    </v-row>

    <v-data-table
      v-model:sort-by="sortBy"
      :headers="headers"
      :items="store.jobs"
      item-key="id"
      hover
      @click:row="(_event: unknown, row: { item: AnsibleJobDTO }) => openJob(row.item.id)"
    >
      <template #item.status="{ item }">
        <job-status-chip :status="item.status" />
      </template>
      <template #item.service="{ item }">
        {{ item.serviceName || '' }}
      </template>
      <template #item.playbook="{ item }">
        <span v-if="item.repo">{{ item.repo }}<span v-if="item.ref">@{{ item.ref }}</span></span>
        <div class="text-body-small">
          {{ item.playbook }}
        </div>
      </template>
      <template #item.createdAt="{ item }">
        {{ formatJobDate(item.createdAt) }}
      </template>
      <template #item.duration="{ item }">
        {{ formatDuration(jobDurationMs(item, now)) }}
      </template>
      <template #item.errorCode="{ item }">
        <span :title="item.errorMessage">{{ item.errorCode }}</span>
      </template>
      <template #item.actions="{ item }">
        <v-btn
          v-if="!isFinalJobStatus(item.status)"
          size="small"
          color="warning"
          variant="tonal"
          prepend-icon="mdi-cancel"
          @click.stop="cancel(item.id)"
        >
          {{ t('drawer.section.admin.ansible-service.jobs.cancel') }}
        </v-btn>
      </template>
      <template #no-data>
        {{ t('drawer.section.admin.ansible-service.jobs.empty') }}
      </template>
    </v-data-table>
  </div>
</template>

<script setup lang="ts">
import {computed, onBeforeUnmount, onMounted, reactive, ref, watch} from "vue";
import {useRouter} from "vue-router";
import {useI18n} from "vue-i18n";
import type {AnsibleJobDTO} from "@/api/ansible-service/client";
import JobStatusChip from "@/components/jobs/JobStatusChip.vue";
import {isUuid, useAnsibleAdminStore} from "@/stores/ansibleAdminStore";
import type {SinceRange} from "@/stores/ansibleAdminStore";
import {JOB_STATUSES, formatDuration, formatJobDate, isFinalJobStatus, jobDurationMs} from "@/utils/jobStatus";

const emit = defineEmits<{ (e: 'cancel-failed', id: string): void }>();

const {t} = useI18n();
const router = useRouter();
const store = useAnsibleAdminStore();

const filter = reactive({...store.filter});
const sortBy = ref([{key: 'createdAt', order: 'desc' as const}]);
const now = ref(Date.now());
let ticker: ReturnType<typeof setInterval> | null = null;

const sinceItems = computed(() => (['1h', '24h', '7d', '30d', 'all'] as SinceRange[]).map(value => ({
    value,
    title: t(`drawer.section.admin.ansible-service.jobs.filter.${value === 'all' ? 'sinceAll' : 'since' + value}`),
})));

const headers = computed(() => {
    const col = (key: string) => t(`drawer.section.admin.ansible-service.jobs.column.${key}`);
    return [
        {title: col('status'), key: 'status'},
        {title: col('owner'), key: 'owner'},
        {title: col('service'), key: 'service', value: (item: AnsibleJobDTO) => item.serviceName ?? ''},
        {title: col('playbook'), key: 'playbook', value: (item: AnsibleJobDTO) => `${item.repo ?? ''} ${item.playbook ?? ''}`},
        {title: col('image'), key: 'image'},
        {title: col('createdAt'), key: 'createdAt'},
        {title: col('duration'), key: 'duration', sortable: false},
        {title: col('errorCode'), key: 'errorCode'},
        {title: col('actions'), key: 'actions', sortable: false},
    ];
});

function resourceIdRule(value: string | null) {
    return !value || isUuid(value) || t('drawer.section.admin.ansible-service.jobs.filter.resourceIdInvalid');
}

let debounce: ReturnType<typeof setTimeout> | null = null;
watch(filter, () => {
    if (debounce) clearTimeout(debounce);
    debounce = setTimeout(() => {
        // a cleared v-text-field yields null
        store.loadAdminJobs({
            status: filter.status ?? null,
            resourceId: filter.resourceId ?? '',
            user: filter.user ?? '',
            since: filter.since,
        }).catch(() => undefined);
    }, 300);
});

function openJob(id?: string) {
    if (id) router.push({path: `/jobs/${id}`});
}

async function cancel(id?: string) {
    if (!id) return;
    try {
        await store.cancelJob(id);
    } catch {
        emit('cancel-failed', id);
    }
}

onMounted(() => {
    ticker = setInterval(() => { now.value = Date.now(); }, 1000);
});
onBeforeUnmount(() => {
    if (ticker) clearInterval(ticker);
    if (debounce) clearTimeout(debounce);
});
</script>
