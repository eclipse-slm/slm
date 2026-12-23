<template>
  <aside
    class="slm-preview"
    :aria-label="$t('devices.preview')"
  >
    <header>
      <span class="slm-card__icon"><v-icon icon="mdi-monitor" /></span>
      <div>
        <h2>{{ device.hostname || device.ip }}</h2>
        <span class="text-muted">{{ device.product }}</span>
      </div>
      <v-btn
        v-for="button in buttons"
        :key="button.icon"
        :icon="button.icon"
        variant="text"
        size="small"
        :disabled="button.disabled"
        :aria-label="button.title"
        :title="button.title"
        @click="button.onClick"
      />
    </header>

    <div class="slm-preview__body">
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
    </div>

    <footer>
      <v-btn
        block
        color="primary"
        prepend-icon="mdi-arrow-right"
        :to="`/resources/instances/${device.id}`"
      >
        {{ $t('devices.open') }}
      </v-btn>
    </footer>
  </aside>
</template>

<script setup lang="ts">
import {computed, onBeforeUnmount, onMounted} from 'vue';
import {useI18n} from 'vue-i18n';
import ApiState from '@/api/apiState';
import type {DeviceItem} from '@/api/resource-management/resourceQueryApi';
import DeviceFacts from '@/components/resources/DeviceFacts.vue';
import {useJobNames} from '@/utils/useJobNames';
import {useServiceName} from '@/components/services/useServiceName';
import {useJobsStore} from '@/stores/jobsStore';
import {useServiceInstancesStore} from '@/stores/serviceInstancesStore';
import JobStatusChip from '@/components/jobs/JobStatusChip.vue';

// Lies above the list, so that the table keeps its size; previous and next refer to the page of the list
const props = defineProps<{device: DeviceItem, first?: boolean, last?: boolean}>();
const emit = defineEmits<{close: [], step: [by: number]}>();
const {t} = useI18n();
const {jobTitle} = useJobNames();
const serviceInstancesStore = useServiceInstancesStore();
const jobsStore = useJobsStore();
const serviceName = useServiceName();
const services = computed(() => serviceInstancesStore.services.filter(({resourceId}) => resourceId === props.device.id));
const jobs = computed(() => jobsStore.jobs.filter(({resourceIds}) => resourceIds?.includes(props.device.id!)).slice(0, 3));

const buttons = computed(() => [
  {icon: 'mdi-chevron-up', title: t('devices.previewPrevious'), disabled: props.first, onClick: () => emit('step', -1)},
  {icon: 'mdi-chevron-down', title: t('devices.previewNext'), disabled: props.last, onClick: () => emit('step', 1)},
  {icon: 'mdi-close', title: t('devices.previewClose'), disabled: false, onClick: () => emit('close')},
]);

// Esc closes a menu or dialog above the panel first
const onKey = (event: KeyboardEvent) => {
  if (event.key === 'Escape' && !document.querySelector('.v-overlay--active')) {
    emit('close');
  }
};
onMounted(() => {
  window.addEventListener('keydown', onKey, true);
  void jobsStore.updateStore();
});
onBeforeUnmount(() => window.removeEventListener('keydown', onKey, true));
</script>

<style lang="scss">
.slm-preview {
  position: fixed;
  top: var(--v-layout-top, 60px);
  right: 0;
  bottom: 0;
  z-index: 1002;
  display: flex;
  flex-direction: column;
  width: 400px;
  background: rgb(var(--v-theme-surface));
  border-left: 1px solid rgb(var(--v-theme-line));
  box-shadow: -12px 0 32px rgb(0 0 0 / 14%);

  header { display: flex; gap: 4px; align-items: center; padding: 16px 28px 16px 20px; border-bottom: 1px solid rgb(var(--v-theme-line)); }
  header > div { flex: 1; min-width: 0; margin-left: 8px; }
  footer { padding: 16px 28px 16px 20px; border-top: 1px solid rgb(var(--v-theme-line)); }
  h2 { font-size: 17px; font-weight: 600; color: rgb(var(--v-theme-heading)); overflow-wrap: anywhere; }
  h3 { margin-bottom: 4px; font-size: 14px; font-weight: 600; color: rgb(var(--v-theme-heading)); }

  &__body { display: grid; flex: 1; gap: 24px; align-content: start; padding: 20px 28px 20px 20px; overflow-y: auto; }

  &__item {
    display: flex;
    gap: 12px;
    align-items: center;
    justify-content: space-between;
    padding: 8px 0;
    color: rgb(var(--v-theme-heading));
    text-decoration: none;
    overflow-wrap: anywhere;

    &:hover { text-decoration: underline; }
  }
}

.slm-preview-enter-active, .slm-preview-leave-active { transition: transform 0.2s ease, opacity 0.2s ease; }
.slm-preview-enter-from, .slm-preview-leave-to { opacity: 0; transform: translateX(40px); }

@media (prefers-reduced-motion: reduce) {
  .slm-preview-enter-active, .slm-preview-leave-active { transition: none; }
}
</style>
