<script setup lang="ts">
import {computed, onMounted, onUnmounted, ref} from "vue";
import {useI18n} from "vue-i18n";
import {storeToRefs} from "pinia";
import ServiceManagementClient from "@/api/service-management/service-management-client";
import logRequestError from "@/api/restApiHelper";
import type {ServiceRollout} from "@/api/service-management/client";
import OverviewHeading from "@/components/base/OverviewHeading.vue";
import RowActionsList from "@/components/tables/RowActionsList.vue";
import ServiceRolloutTargetsTable from "@/components/service_rollouts/ServiceRolloutTargetsTable.vue";
import {isRolloutInProgress, rolloutProgress, rolloutStateColor} from "@/components/service_rollouts/serviceRollouts";
import {useServiceRolloutActions} from "@/components/service_rollouts/useServiceRolloutActions";
import {useServiceOfferingsStore} from "@/stores/serviceOfferingsStore";

/** One rollout with its targets; refreshes while it is in progress. */
const props = defineProps<{ serviceRolloutId: string }>();

const {t} = useI18n();
const serviceOfferingsStore = useServiceOfferingsStore();
const {serviceOfferingById} = storeToRefs(serviceOfferingsStore);

const rollout = ref<ServiceRollout | null>(null);
const notFound = ref(false);
let timer: ReturnType<typeof setInterval> | undefined;

const {actions} = useServiceRolloutActions(updated => { rollout.value = updated; });
const progress = computed(() => rolloutProgress(rollout.value));
const offering = computed(() => serviceOfferingById.value(rollout.value?.serviceOfferingId));
const targetVersion = computed(() => {
  const id = rollout.value?.targetServiceOfferingVersionId;
  return offering.value?.versions?.find((v: { id: string }) => v.id === id)?.version ?? null;
});

function load() {
  ServiceManagementClient.serviceRolloutsApi.getServiceRollout(props.serviceRolloutId).then(response => {
    rollout.value = response.data;
  }).catch(e => {
    notFound.value = e?.response?.status === 404;
    logRequestError(e);
  });
}

onMounted(() => {
  serviceOfferingsStore.updateStore();
  load();
  timer = setInterval(() => {
    if (isRolloutInProgress(rollout.value)) {
      load();
    }
  }, 5000);
});
onUnmounted(() => clearInterval(timer));
</script>

<template>
  <v-container fluid>
    <base-material-card>
      <template #heading>
        <overview-heading :text="`${t('ServiceRollouts.rollout')} ${offering?.name ?? ''}`" />
      </template>
      <v-card-text v-if="notFound">
        {{ t('ServiceRollouts.notFound') }}
      </v-card-text>
      <v-card-text v-else-if="rollout">
        <v-row>
          <v-col cols="9">
            <v-table density="compact">
              <tbody>
                <tr>
                  <td>{{ t('ServiceRollouts.headers.state') }}</td>
                  <td>
                    <v-chip
                      :color="rolloutStateColor(rollout.state)"
                      size="small"
                      label
                    >
                      {{ rollout.state }}
                    </v-chip>
                    <span class="ml-2 text-caption">{{ rollout.stateMessage }}</span>
                  </td>
                </tr>
                <tr v-if="rollout.changeRequestId">
                  <td>{{ t('ServiceRollouts.changeRequest') }}</td>
                  <td>
                    <router-link :to="`/change-requests/${rollout.changeRequestId}`">
                      {{ t('ServiceRollouts.showChangeRequest') }}
                    </router-link>
                  </td>
                </tr>
                <tr>
                  <td>{{ t('ServiceRollouts.headers.mode') }}</td>
                  <td>
                    {{ t(`ServiceRollouts.modes.${rollout.mode}`) }}
                    <span v-if="targetVersion">{{ targetVersion }}</span>
                  </td>
                </tr>
                <tr>
                  <td>{{ t('ServiceRollouts.headers.progress') }}</td>
                  <td>
                    {{ t('ServiceRollouts.progressDetail', progress) }}
                  </td>
                </tr>
                <tr>
                  <td>{{ t('ServiceRollouts.maxParallel') }} / {{ t('ServiceRollouts.maxFailures') }}</td>
                  <td>{{ rollout.maxParallel }} / {{ rollout.maxFailures }}</td>
                </tr>
                <tr v-if="rollout.reason">
                  <td>{{ t('ServiceRollouts.reason') }}</td>
                  <td>{{ rollout.reason }}</td>
                </tr>
                <tr>
                  <td>{{ t('ServiceRollouts.headers.created') }}</td>
                  <td>{{ new Date(rollout.created!).toLocaleString() }}</td>
                </tr>
                <tr v-if="rollout.finished">
                  <td>{{ t('ServiceRollouts.headers.finished') }}</td>
                  <td>{{ new Date(rollout.finished).toLocaleString() }}</td>
                </tr>
              </tbody>
            </v-table>
          </v-col>
          <v-col cols="3">
            <RowActionsList :items="actions(rollout)" />
          </v-col>
        </v-row>
        <v-progress-linear
          class="my-4"
          :model-value="progress.total ? 100 * progress.done / progress.total : 0"
          :color="progress.failed > 0 ? 'error' : 'success'"
          height="8"
        />
        <v-alert
          v-if="rollout.hiddenTargets"
          class="mb-4"
          type="info"
          variant="tonal"
          density="compact"
        >
          {{ t('ServiceRollouts.hiddenTargets', {n: rollout.hiddenTargets}) }}
        </v-alert>
        <ServiceRolloutTargetsTable :targets="rollout.targets ?? []" />
      </v-card-text>
    </base-material-card>
  </v-container>
</template>
