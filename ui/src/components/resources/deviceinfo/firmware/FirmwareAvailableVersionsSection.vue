<script setup lang="ts">
import {useGatedResourceJobsStore} from "@/stores/gatedResourceJobsStore";
import { computed, nextTick, ref, watch } from "vue";
import { useI18n } from "vue-i18n";
import { useToast } from "@/utils/toast";
import RowWithLabel from "@/components/base/RowWithLabel.vue";
import ConfirmDialog from "@/components/base/ConfirmDialog.vue";
import ResourceManagementClient from "@/api/resource-management/resource-management-client";
import formatDate from "@/utils/dateUtils";
import { downloadItem, humanFileSize } from "@/utils/firmwareUtils";
import type { PropType } from "vue";
import type { FirmwareVersionDetails, UpdateInformationResource } from "@/api/resource-management/client";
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
});


const emit = defineEmits<{ "update-started": []; stateChanged: [SectionStateChangeEvent] }>();

const hasUpdateInfo = computed(() => !!props.firmwareUpdateInformation);

watch(
  () => [props.resourceId, props.firmwareUpdateInformation],
  async () => {
    emit("stateChanged", { state: SectionState.Loading });
    await nextTick();
    if (hasUpdateInfo.value) {
      emit("stateChanged", { state: SectionState.Loaded });
    }
  },
  { immediate: true }
);

const filesTableHeaders = computed(() => [
  { title: t('devices.name'), key: "fileName", value: "fileName" },
  { title: t('devices.firmwareTab.size'), key: "fileSize", value: "fileSizeBytes" },
  { title: t('devices.firmwareTab.date'), key: "fileUploadDate", value: "uploadDate" },
  { title: t('devices.actions'), key: "fileActions", value: "fileActions" },
]);

const availableVersions = computed(
  () => props.firmwareUpdateInformation?.availableFirmwareVersions ?? []
);

const selectedFirmwareVersion = ref<FirmwareVersionDetails | null>(null);
const showConfirmFirmwareUpdateInstallation = ref(false);

function installFirmwareUpdate() {
  if (!selectedFirmwareVersion.value?.softwareNameplateSubmodelId) {
    $toast.error(t('devices.firmwareTab.noVersion'));
    return;
  }
  const softwareNameplateSubmodelIdBase64Encoded = btoa(
    selectedFirmwareVersion.value.softwareNameplateSubmodelId
  );
  ResourceManagementClient.resourcesUpdatesApi
    .startFirmwareUpdateOnResource(
      props.resourceId,
      softwareNameplateSubmodelIdBase64Encoded
    )
    .then((response) => {
      if (useGatedResourceJobsStore().noticeIfWaiting(response)) {
        return;
      }
      emit("update-started");
      $toast.info(t('devices.firmwareTab.prepareStarted'));
    })
    .catch((e) => {
      console.error("Error starting firmware update preparation:", e);
      $toast.error(t('devices.firmwareTab.prepareFailed'));
    })
    .finally(() => {
      selectedFirmwareVersion.value = null;
    });
}
</script>

<template>
  <RowWithLabel
    :label="$t('devices.firmwareTab.availableVersions')"
    :divider="true"
  >
    <template #content>
      <div v-if="availableVersions?.length === 0">
        {{ $t('devices.firmwareTab.noUpdates') }}
      </div>
      <v-expansion-panels
        v-else
        variant="accordion"
        flat
      >
        <v-expansion-panel
          v-for="firmwareVersion in availableVersions"
          :key="firmwareVersion.version"
          expand
        >
          <template #title>
            <div style="display: flex; align-items: center; justify-content: space-between; width: 100%;">
              <v-row>
                <v-col>
                  <span>{{ firmwareVersion.version }}</span>
                </v-col>
                <v-col cols="auto">
                  <base-status-chip
                    v-if="firmwareVersion.version === firmwareUpdateInformation?.currentFirmwareVersion?.version"
                    tone="success"
                    :text="$t('devices.installed')"
                  />
                  <div v-else>
                    <v-btn
                      v-if="firmwareVersion.firmwareUpdateFile"
                      color="primary"
                      size="small"
                      :disabled="firmwareUpdateInformation.isUpdateInProgress"
                      @click.stop="selectedFirmwareVersion = firmwareVersion; showConfirmFirmwareUpdateInstallation = true;"
                    >
                      {{ $t('devices.firmwareTab.install') }}
                      <ConfirmDialog
                        :show="showConfirmFirmwareUpdateInstallation"
                        :title="$t('devices.firmwareTab.installTitle')"
                        :text="$t('devices.firmwareTab.installText', {version: selectedFirmwareVersion?.version})"
                        :confirm-button-label="$t('devices.firmwareTab.install')"
                        :cancel-button-label="$t('devices.cancel')"
                        @confirmed="showConfirmFirmwareUpdateInstallation = false; installFirmwareUpdate()"
                        @canceled="showConfirmFirmwareUpdateInstallation = false"
                      />
                    </v-btn>
                  </div>
                </v-col>
              </v-row>
            </div>
          </template>
          <template #text>
            <RowWithLabel
              :label="$t('devices.firmwareTab.version')"
              :text="firmwareVersion.version"
            />
            <RowWithLabel
              :label="$t('devices.firmwareTab.date')"
              :text="firmwareVersion.date"
            />
            <RowWithLabel :label="$t('devices.firmwareTab.uri')">
              <template #content>
                <a
                  :href="firmwareVersion.installationUri"
                  target="_blank"
                >{{ firmwareVersion.installationUri }}</a>
              </template>
            </RowWithLabel>
            <RowWithLabel
              :label="$t('devices.firmwareTab.checksum')"
              :text="firmwareVersion.installationChecksum"
            />
            <RowWithLabel :label="$t('devices.firmwareTab.file')">
              <template #content>
                <v-data-table
                  v-if="firmwareVersion.firmwareUpdateFile"
                  :headers="filesTableHeaders"
                  :items="[ firmwareVersion.firmwareUpdateFile ]"
                  hide-default-footer
                >
                  <template #item.fileSize="{ item }">
                    {{ humanFileSize(item.fileSizeBytes) }}
                  </template>
                  <template #item.fileUploadDate="{ item }">
                    {{ formatDate(item.uploadDate) }}
                  </template>
                  <template #item.fileActions="{ item }">
                    <v-icon
                      class="ml-4"
                      color="secondary"
                      @click.prevent="downloadItem(item)"
                    >
                      mdi-download
                    </v-icon>
                  </template>
                </v-data-table>
                <div v-else>
                  {{ $t('devices.firmwareTab.noFile') }}
                </div>
              </template>
            </RowWithLabel>
          </template>
        </v-expansion-panel>
      </v-expansion-panels>
    </template>
  </RowWithLabel>
</template>
