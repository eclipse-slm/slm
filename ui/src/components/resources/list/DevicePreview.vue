<template>
  <PreviewPanel
    :label="$t('devices.preview')"
    icon="mdi-monitor"
    :title="device.hostname || device.ip || device.id!"
    :subtitle="device.product"
    :to="`/resources/instances/${device.id}`"
    :open-title="$t('devices.open')"
    :previous-title="$t('devices.previewPrevious')"
    :next-title="$t('devices.previewNext')"
    :close-title="$t('devices.previewClose')"
    :first="first"
    :last="last"
    @close="emit('close')"
    @step="by => emit('step', by)"
  >
    <DeviceFacts :device="device" />
    <section>
      <h3>{{ $t('devices.services') }}</h3>
      <router-link
        v-for="service in services"
        :key="service.id"
        class="slm-preview__item"
        :to="{path: '/services/instances', query: {service: service.id}}"
      >
        {{ serviceName(service) }}
      </router-link>
      <p
        v-if="services.length === 0"
        class="text-muted"
      >
        {{ $t('devices.none') }}
      </p>
    </section>
    <section>
      <h3>{{ $t('devices.previewJobs') }}</h3>
      <router-link
        v-for="job in jobs"
        :key="job.id"
        class="slm-preview__item"
        :to="`/jobs/${job.id}`"
      >
        <span>{{ jobTitle(job) }}</span>
        <JobStatusChip :status="job.status" />
      </router-link>
      <p
        v-if="jobs.length === 0"
        class="text-muted"
      >
        {{ jobsStore.apiState === ApiState.ERROR ? $t('jobs.loadFailed') : $t('devices.previewNoJobs') }}
      </p>
    </section>
  </PreviewPanel>
</template>

<script setup lang="ts">
import {computed} from 'vue';
import ApiState from '@/api/apiState';
import type {DeviceItem} from '@/api/resource-management/resourceQueryApi';
import PreviewPanel from '@/components/base/PreviewPanel.vue';
import DeviceFacts from '@/components/resources/DeviceFacts.vue';
import {useJobNames} from '@/utils/useJobNames';
import {useServiceName} from '@/components/services/useServiceName';
import {useJobsStore} from '@/stores/jobsStore';
import {useServiceInstancesStore} from '@/stores/serviceInstancesStore';
import JobStatusChip from '@/components/jobs/JobStatusChip.vue';

const props = defineProps<{device: DeviceItem, first?: boolean, last?: boolean}>();
const emit = defineEmits<{close: [], step: [by: number]}>();
const {jobTitle} = useJobNames();
const serviceInstancesStore = useServiceInstancesStore();
const jobsStore = useJobsStore();
const serviceName = useServiceName();
const services = computed(() => serviceInstancesStore.services.filter(({resourceId}) => resourceId === props.device.id));
const jobs = computed(() => jobsStore.jobs.filter(({resourceIds}) => resourceIds?.includes(props.device.id!)).slice(0, 3));

void jobsStore.updateStore();
</script>
