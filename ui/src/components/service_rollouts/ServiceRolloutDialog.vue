<script setup lang="ts">
import {computed, ref, watch} from "vue";
import {useI18n} from "vue-i18n";
import {useRouter} from "vue-router";
import {useToast} from "vue-toast-notification";
import ServiceManagementClient from "@/api/service-management/service-management-client";
import logRequestError from "@/api/restApiHelper";
import type {ServiceRollout, ServiceRolloutRequest} from "@/api/service-management/client";
import ServiceRolloutTargetsTable from "@/components/service_rollouts/ServiceRolloutTargetsTable.vue";
import {modeNeedsTargetVersion, rolloutProgress} from "@/components/service_rollouts/serviceRollouts";

/**
 * Creates a rollout (fleet update / rollback) for instances of one service offering: the selected instances, or all
 * instances of the offering (serviceInstanceIds empty). The planned targets are shown as preview before the start.
 */
const props = withDefaults(defineProps<{
  show: boolean;
  serviceOfferingId: string;
  serviceInstanceIds?: string[];
  initialVersionId?: string | null;
}>(), {serviceInstanceIds: () => [], initialVersionId: null});

const emit = defineEmits<{
  (e: 'closed'): void;
  (e: 'created', rollout: ServiceRollout): void;
}>();

const {t} = useI18n();
const router = useRouter();
const $toast = useToast();

interface VersionItem { id: string; version: string }

const offeringName = ref('');
const versions = ref<VersionItem[]>([]);
const mode = ref<string>('UPDATE_TO_VERSION');
const targetVersionId = ref<string | null>(null);
const currentVersionId = ref<string | null>(null);
const maxParallel = ref(1);
const maxFailures = ref(1);
const reason = ref('');
const preview = ref<ServiceRollout | null>(null);
const busy = ref(false);
const error = ref<string | null>(null);

const modes = computed(() => ['UPDATE_TO_VERSION', 'ROLLBACK_TO_PREVIOUS', 'ROLLBACK_TO_VERSION']
  .map(value => ({value, title: t(`ServiceRollouts.modes.${value}`)})));
const needsVersion = computed(() => modeNeedsTargetVersion(mode.value));
const selectionText = computed(() => props.serviceInstanceIds.length > 0
  ? t('ServiceRollouts.selectedInstances', {n: props.serviceInstanceIds.length})
  : t('ServiceRollouts.allInstances'));
const progress = computed(() => rolloutProgress(preview.value));
const canSubmit = computed(() => !busy.value && (!needsVersion.value || targetVersionId.value != null)
  && maxParallel.value >= 1 && maxFailures.value >= 1);

watch(() => props.show, show => {
  if (show) {
    reset();
    loadOffering();
  }
}, {immediate: true});

// Any change of the form invalidates the preview
watch([mode, targetVersionId, currentVersionId, maxParallel, maxFailures], () => {
  preview.value = null;
});

function reset() {
  mode.value = 'UPDATE_TO_VERSION';
  targetVersionId.value = props.initialVersionId;
  currentVersionId.value = null;
  maxParallel.value = 1;
  maxFailures.value = 1;
  reason.value = '';
  preview.value = null;
  error.value = null;
}

function loadOffering() {
  ServiceManagementClient.serviceOfferingsApi.getServiceOfferingById(props.serviceOfferingId, false).then(response => {
    const offering = response.data as { name?: string; versions?: VersionItem[] };
    offeringName.value = offering.name ?? '';
    versions.value = [...(offering.versions ?? [])];
  }).catch(logRequestError);
}

function request(): ServiceRolloutRequest {
  return {
    serviceOfferingId: props.serviceOfferingId,
    mode: mode.value as ServiceRolloutRequest['mode'],
    targetServiceOfferingVersionId: needsVersion.value ? targetVersionId.value ?? undefined : undefined,
    serviceInstanceIds: props.serviceInstanceIds.length > 0 ? props.serviceInstanceIds : undefined,
    currentServiceOfferingVersionId: currentVersionId.value ?? undefined,
    maxParallel: Number(maxParallel.value),
    maxFailures: Number(maxFailures.value),
    reason: reason.value || undefined,
  };
}

function errorMessage(e: unknown): string {
  const response = (e as { response?: { data?: { message?: string } } }).response;
  return response?.data?.message || String(e);
}

function onPreview() {
  busy.value = true;
  error.value = null;
  ServiceManagementClient.serviceRolloutsApi.previewServiceRollout(request()).then(response => {
    preview.value = response.data;
  }).catch(e => {
    error.value = errorMessage(e);
    logRequestError(e);
  }).finally(() => {
    busy.value = false;
  });
}

function onStart() {
  busy.value = true;
  error.value = null;
  ServiceManagementClient.serviceRolloutsApi.createServiceRollout(request()).then(response => {
    $toast.info(t(response.data.state === 'PENDING_APPROVAL' ? 'ServiceRollouts.awaitingApproval' : 'ServiceRollouts.started'));
    emit('created', response.data);
    emit('closed');
    router.push(`/services/rollouts/${response.data.id}`);
  }).catch(e => {
    error.value = errorMessage(e);
    logRequestError(e);
  }).finally(() => {
    busy.value = false;
  });
}
</script>

<template>
  <v-dialog
    :model-value="props.show"
    max-width="1000"
    @update:model-value="value => { if (!value) emit('closed') }"
  >
    <v-card>
      <v-toolbar color="primary">
        <v-toolbar-title>{{ t('ServiceRollouts.dialogTitle', {name: offeringName}) }}</v-toolbar-title>
      </v-toolbar>
      <v-card-text>
        <p class="mb-4">
          {{ selectionText }}
        </p>
        <v-row>
          <v-col cols="6">
            <v-select
              v-model="mode"
              :items="modes"
              :label="t('ServiceRollouts.mode')"
              density="compact"
            />
          </v-col>
          <v-col cols="6">
            <v-select
              v-if="needsVersion"
              v-model="targetVersionId"
              :items="versions"
              item-title="version"
              item-value="id"
              :label="t('ServiceRollouts.targetVersion')"
              density="compact"
            />
          </v-col>
          <v-col
            v-if="props.serviceInstanceIds.length === 0"
            cols="6"
          >
            <v-select
              v-model="currentVersionId"
              :items="versions"
              item-title="version"
              item-value="id"
              :label="t('ServiceRollouts.currentVersionFilter')"
              clearable
              density="compact"
            />
          </v-col>
          <v-col cols="3">
            <v-text-field
              v-model.number="maxParallel"
              type="number"
              min="1"
              :label="t('ServiceRollouts.maxParallel')"
              density="compact"
            />
          </v-col>
          <v-col cols="3">
            <v-text-field
              v-model.number="maxFailures"
              type="number"
              min="1"
              :label="t('ServiceRollouts.maxFailures')"
              :hint="t('ServiceRollouts.maxFailuresHint')"
              density="compact"
            />
          </v-col>
          <v-col cols="12">
            <v-text-field
              v-model="reason"
              :label="t('ServiceRollouts.reason')"
              maxlength="1000"
              density="compact"
            />
          </v-col>
        </v-row>

        <v-alert
          v-if="error"
          type="error"
          density="compact"
          class="mb-2"
        >
          {{ error }}
        </v-alert>

        <div v-if="preview">
          <p class="mb-2">
            {{ t('ServiceRollouts.planned', {pending: progress.pending, total: progress.total, skipped: progress.skipped}) }}
          </p>
          <ServiceRolloutTargetsTable :targets="preview.targets ?? []" />
        </div>
      </v-card-text>
      <v-card-actions>
        <v-spacer />
        <v-btn
          variant="text"
          @click="emit('closed')"
        >
          {{ t('ServiceRollouts.close') }}
        </v-btn>
        <v-btn
          variant="text"
          :disabled="!canSubmit"
          :loading="busy && !preview"
          @click="onPreview"
        >
          {{ t('ServiceRollouts.preview') }}
        </v-btn>
        <v-btn
          color="secondary"
          variant="flat"
          :disabled="!canSubmit || !preview || progress.pending === 0"
          :loading="busy && !!preview"
          @click="onStart"
        >
          {{ t('ServiceRollouts.start') }}
        </v-btn>
      </v-card-actions>
    </v-card>
  </v-dialog>
</template>
