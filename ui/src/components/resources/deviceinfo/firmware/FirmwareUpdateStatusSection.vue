<script setup lang="ts">
import {useGatedResourceJobsStore} from "@/stores/gatedResourceJobsStore";
import { computed, nextTick, watch } from "vue";
import { useI18n } from "vue-i18n";
import { useToast } from "@/utils/toast";
import RowWithLabel from "@/components/base/RowWithLabel.vue";
import ProgressCircular from "@/components/base/ProgressCircular.vue";
import { FirmwareUpdateJobState, FirmwareUpdateStatus, type FirmwareUpdateJob, type UpdateInformationResource } from "@/api/resource-management/client";
import ResourceManagementClient from "@/api/resource-management/resource-management-client";
import { getVersionTextOfSoftwareNameplate } from "@/utils/firmwareUtils";
import type { PropType } from "vue";
import { SectionState, type SectionStateChangeEvent } from "@/components/resources/deviceinfo/firmware/sectionState";

const $toast = useToast();
const {t} = useI18n();

const props = defineProps({
  resourceId: {
    type: String,
    required: true,
  },
  firmwareUpdateInformation: {
    type: Object as PropType<UpdateInformationResource>,
    required: true,
  },
  firmwareUpdateJobs: {
    type: Array as PropType<FirmwareUpdateJob[]>,
    required: true,
  },
});


const emit = defineEmits<{ "activate-started": []; stateChanged: [SectionStateChangeEvent] }>();

const firstJob = computed(() => props.firmwareUpdateJobs?.[0]);
const availableVersions = computed(
  () => props.firmwareUpdateInformation?.availableFirmwareVersions ?? []
);
const hasUpdateInfo = computed(() => !!props.firmwareUpdateInformation);

watch(
  () => [props.resourceId, props.firmwareUpdateInformation, props.firmwareUpdateJobs],
  async () => {
    emit("stateChanged", { state: SectionState.Loading });
    await nextTick();
    if (hasUpdateInfo.value) {
      emit("stateChanged", { state: SectionState.Loaded });
    }
  },
  { immediate: true }
);

function activateFirmwareUpdate(firmwareUpdateJobId: string) {
  ResourceManagementClient.resourcesUpdatesApi
    .activateFirmwareUpdateOnResource(props.resourceId, firmwareUpdateJobId)
    .then((response) => {
      if (useGatedResourceJobsStore().noticeIfWaiting(response)) {
        return;
      }
      $toast.info(t('devices.firmwareTab.activateStarted'));
      emit("activate-started");
    })
    .catch((e) => {
      console.error("Error starting firmware update activation:", e);
      $toast.error(t('devices.firmwareTab.activateFailed'));
    });
}
</script>

<template>
  <RowWithLabel :label="$t('devices.firmwareTab.status')">
    <template #content>
      <v-row
        v-if="firmwareUpdateInformation.isUpdateInProgress"
        class="ma-1"
      >
        <div v-if="firstJob?.state !== FirmwareUpdateJobState.Prepared">
          <progress-circular
            size="20"
            width="2"
          />
          <v-chip
            color="primary"
            variant="elevated"
            class="mx-8"
            label
            size="small"
          >
            {{ firstJob?.state }}
          </v-chip>
        </div>
        <div v-else>
          {{ $t('devices.firmwareTab.prepared', {version: getVersionTextOfSoftwareNameplate(availableVersions, firstJob?.softwareNameplateId)}) }}

          <v-icon class="mx-2">
            mdi-arrow-right
          </v-icon>
          <v-btn
            class="mx-2"
            color="primary"
            size="small"
            @click="activateFirmwareUpdate(firstJob.id)"
          >
            {{ $t('devices.firmwareTab.activate') }}
          </v-btn>
        </div>
      </v-row>

      <v-row
        v-else
        class="ma-1"
      >
        <base-status-chip
          v-if="firmwareUpdateInformation.firmwareUpdateStatus === FirmwareUpdateStatus.UpToDate"
          tone="success"
          :text="$t('devices.upToDate')"
        />
        <base-status-chip
          v-else-if="firmwareUpdateInformation.firmwareUpdateStatus === FirmwareUpdateStatus.UpdateAvailable"
          tone="warning"
          icon="mdi-arrow-up"
          :text="$t('devices.state.UPDATE_AVAILABLE')"
        />
        <base-status-chip
          v-else
          icon="mdi-help"
          :text="$t('devices.unknown')"
        />
      </v-row>
    </template>
  </RowWithLabel>
</template>
