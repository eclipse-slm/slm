<template>
  <base-material-card :title="$t('about.components')">
    <v-table>
      <thead>
        <tr>
          <th>{{ $t('about.component') }}</th>
          <th>{{ $t('about.version') }}</th>
          <th>{{ $t('about.built') }}</th>
          <th>{{ $t('about.status') }}</th>
        </tr>
      </thead>
      <tbody>
        <tr
          v-for="entry in components"
          :key="entry.name"
        >
          <td>{{ entry.name }}</td>
          <td class="mono">
            {{ entry.version ?? '–' }}
          </td>
          <td>{{ builtAt(entry.buildTime) }}</td>
          <td>
            <base-status-chip
              v-if="entry.status === 'UP'"
              tone="success"
              :text="$t('about.up')"
            />
            <base-status-chip
              v-else-if="entry.status"
              tone="error"
              :text="$t('about.down')"
            />
            <base-status-chip
              v-else-if="!entry.loading"
              icon="mdi-help"
              :text="$t('about.unknown')"
            />
          </td>
        </tr>
      </tbody>
    </v-table>
  </base-material-card>
</template>

<script setup lang="ts">
import {onMounted, ref} from 'vue';
import {formatJobDate} from '@/utils/jobStatus';
import NotificationServiceActuatorRestApi from '@/api/notification-service/notificationServiceActuatorRestApi';
import PlatformManagementActuatorRestApi from '@/api/platform-management/platformManagementActuatorRestApi';
import ResourceManagementActuatorRestApi from '@/api/resource-management/resourceManagementActuatorRestApi';
import ServiceManagementActuatorRestApi from '@/api/service-management/serviceManagementActuatorRestApi';
import product from '@/customization/product';
import {useEnvStore} from '@/stores/environmentStore';

/** Reproducible builds have a fixed time long ago instead of the real one. */
function builtAt(time?: string): string {
  return time && new Date(time).getFullYear() > 2000 ? formatJobDate(time, false) : '–';
}

interface ComponentVersion {
  name: string;
  version?: string;
  buildTime?: string;
  status?: string;
  loading: boolean;
}

const envStore = useEnvStore();

const SERVICES = [
  {name: 'Platform Management', api: PlatformManagementActuatorRestApi},
  {name: 'Notification Service', api: NotificationServiceActuatorRestApi},
  {name: 'Resource Management', api: ResourceManagementActuatorRestApi},
  {name: 'Service Management', api: ServiceManagementActuatorRestApi},
];

const components = ref<ComponentVersion[]>([
  {name: 'UI', version: envStore.appVersion, buildTime: import.meta.env.VITE_APP_BUILD_TIME, status: 'UP', loading: false},
  ...SERVICES.map(service => ({name: service.name, loading: true})),
  ...(product.components ?? []).map(component => ({name: component.name, loading: true})),
]);

function update(name: string, values: Partial<ComponentVersion>) {
  Object.assign(components.value.find(entry => entry.name === name) ?? {}, {...values, loading: false});
}

onMounted(() => {
  SERVICES.forEach(async ({name, api}) => {
    // Failed requests are logged by the API classes and return undefined
    const [info, health] = await Promise.all([api.getInfo(), api.getHealth()]);
    update(name, {version: info?.build?.version, buildTime: info?.build?.time, status: health?.status});
  });
  product.components?.forEach(async component => {
    const version = await component.version().catch(() => undefined);
    update(component.name, {version, status: version ? 'UP' : undefined});
  });
});

defineExpose({components});
</script>
