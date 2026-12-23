<script setup lang="ts">
import ResourceManagementClient from "@/api/resource-management/resource-management-client";
import {computed, onMounted, ref} from "vue";
import {useToast} from "@/utils/toast";
import ProgressCircular from "@/components/base/ProgressCircular.vue";
import ConfirmDialog from "@/components/base/ConfirmDialog.vue";
import logRequestError from "@/api/restApiHelper";
import type {DataPoint, DeviceInterface} from "@/api/resource-management/client";

const $toast = useToast();

const props = defineProps({
  resourceId: {
    type: String,
    required: true,
  },
});

const PROTOCOLS = ["http", "https", "mqtt", "mqtts", "modbus-tcp", "opcua", "tcp"];
const SECURITIES = ["nosec", "basic", "bearer"];
const VALUE_TYPES = ["string", "number", "integer", "boolean"];
const NAME_RULE = /^[a-z][a-z0-9_]{0,31}$/;
const DATA_POINT_NAME_RULE = /^[A-Za-z][A-Za-z0-9_]{0,63}$/;

const loading = ref(false);
const saving = ref(false);
const interfaces = ref<DeviceInterface[]>([]);

const showDialog = ref(false);
const isNew = ref(true);
const form = ref<DeviceInterface>(emptyInterface());
const showDeleteDialog = ref(false);
const interfaceToDelete = ref<string>("");

function emptyInterface(): DeviceInterface {
  return {name: "", title: "", protocol: "tcp", host: "", port: undefined, path: "", contentType: "",
    security: "nosec", purposes: [], dataPoints: []};
}

const tableHeaders = [
  {title: "Name", key: "name", width: "18%"},
  {title: "Protocol", key: "protocol", width: "10%"},
  {title: "Host", key: "host", width: "20%"},
  {title: "Port", key: "port", width: "8%"},
  {title: "Path", key: "path", width: "14%"},
  {title: "Security", key: "security", width: "10%"},
  {title: "Data points", key: "dataPoints", width: "10%"},
  {title: "Actions", key: "actions", width: "10%", sortable: false},
];

const isHttp = computed(() => form.value.protocol === "http" || form.value.protocol === "https");

const nameValid = computed(() => NAME_RULE.test(form.value.name ?? "") && !(form.value.name ?? "").includes("__"));
const portValid = computed(() => Number.isInteger(form.value.port) && form.value.port! >= 1 && form.value.port! <= 65535);
const dataPointsValid = computed(() => {
  const names = (form.value.dataPoints ?? []).map(dp => dp.name ?? "");
  return (form.value.dataPoints ?? []).every(dp => DATA_POINT_NAME_RULE.test(dp.name ?? "") && (dp.address ?? "").trim() !== "")
      && new Set(names).size === names.length;
});
const formValid = computed(() => nameValid.value && portValid.value && dataPointsValid.value);

function load() {
  loading.value = true;
  ResourceManagementClient.resourceInterfacesApi.getInterfacesOfResource(props.resourceId)
    .then(response => {
      interfaces.value = response.data;
    })
    .catch(e => {
      logRequestError(e);
      $toast.error("Failed to load the interfaces");
    })
    .finally(() => {
      loading.value = false;
    });
}

onMounted(load);

function onAdd() {
  isNew.value = true;
  form.value = emptyInterface();
  showDialog.value = true;
}

function onEdit(item: DeviceInterface) {
  isNew.value = false;
  form.value = JSON.parse(JSON.stringify(item));
  form.value.dataPoints = form.value.dataPoints ?? [];
  form.value.purposes = form.value.purposes ?? [];
  showDialog.value = true;
}

function addDataPoint() {
  form.value.dataPoints = [...(form.value.dataPoints ?? []),
    {name: "", address: "", valueType: "number", unit: "", writable: false} as DataPoint];
}

function removeDataPoint(index: number) {
  form.value.dataPoints = (form.value.dataPoints ?? []).filter((_, i) => i !== index);
}

function blankToUndefined(value?: string) {
  return value && value.trim() !== "" ? value.trim() : undefined;
}

function onSave() {
  const body: DeviceInterface = {
    ...form.value,
    title: blankToUndefined(form.value.title),
    host: blankToUndefined(form.value.host),
    path: isHttp.value ? blankToUndefined(form.value.path) : undefined,
    contentType: blankToUndefined(form.value.contentType),
    dataPoints: (form.value.dataPoints ?? []).map(dp => ({
      ...dp,
      valueType: blankToUndefined(dp.valueType),
      unit: blankToUndefined(dp.unit),
    })),
  };
  saving.value = true;
  ResourceManagementClient.resourceInterfacesApi.putInterfaceOfResource(props.resourceId, body.name!, body)
    .then(() => {
      $toast.info(`Interface '${body.name}' saved`);
      showDialog.value = false;
      load();
    })
    .catch(e => {
      logRequestError(e);
      $toast.error(`Failed to save interface '${body.name}': ${e?.response?.data?.message ?? e?.message ?? ""}`);
    })
    .finally(() => {
      saving.value = false;
    });
}

function onDelete(name: string) {
  interfaceToDelete.value = name;
  showDeleteDialog.value = true;
}

function onDeleteConfirmed() {
  showDeleteDialog.value = false;
  const name = interfaceToDelete.value;
  ResourceManagementClient.resourceInterfacesApi.deleteInterfaceOfResource(props.resourceId, name)
    .then(() => {
      $toast.info(`Interface '${name}' deleted`);
      load();
    })
    .catch(e => {
      logRequestError(e);
      $toast.error(`Failed to delete interface '${name}'`);
    });
}
</script>

<template>
  <div>
    <div v-if="loading">
      <progress-circular />
    </div>

    <div v-else>
      <div class="d-flex align-center mb-2">
        <span class="text-body-2">
          Where services of this device are reached and which values they offer. They appear in the
          Asset Interfaces Description (AID) of the device.
        </span>
        <v-spacer />
        <v-btn
          id="button-add-interface"
          color="primary"
          prepend-icon="mdi-plus"
          @click="onAdd"
        >
          Add interface
        </v-btn>
      </div>

      <div v-if="interfaces.length === 0">
        No interfaces entered
      </div>

      <v-data-table
        v-else
        :headers="tableHeaders"
        :items="interfaces"
        item-key="name"
        hide-default-footer
        items-per-page="-1"
        class="elevation-0"
      >
        <template #item.host="{ item }">
          <span>{{ item.host ?? "(address of the device)" }}</span>
        </template>
        <template #item.dataPoints="{ item }">
          <span>{{ item.dataPoints?.length ?? 0 }}</span>
        </template>
        <template #item.actions="{ item }">
          <v-btn
            class="ma-1"
            size="small"
            icon="mdi-pencil"
            @click.stop="onEdit(item)"
          />
          <v-btn
            color="error"
            class="ma-1"
            size="small"
            icon="mdi-trash-can"
            @click.stop="onDelete(item.name!)"
          />
        </template>
      </v-data-table>

      <v-dialog
        v-model="showDialog"
        width="900"
        scrollable
      >
        <!-- the design shows the overflow of cards: without this the buttons leave the screen with many data points -->
        <v-card style="min-height: 0">
          <v-card-title>{{ isNew ? "Add interface" : `Edit interface '${form.name}'` }}</v-card-title>
          <v-card-text>
            <v-text-field
              v-model="form.name"
              label="Name"
              hint="Lower case letters, digits and _, e.g. opcua"
              persistent-hint
              :disabled="!isNew"
              :error="form.name !== '' && !nameValid"
            />
            <v-text-field
              v-model="form.title"
              label="Title (optional)"
            />
            <v-select
              v-model="form.protocol"
              label="Protocol"
              :items="PROTOCOLS"
            />
            <v-text-field
              v-model="form.host"
              label="Host (optional)"
              hint="Empty: IP address of the device"
              persistent-hint
            />
            <v-text-field
              v-model.number="form.port"
              label="Port"
              type="number"
              :error="form.port !== undefined && !portValid"
            />
            <v-text-field
              v-if="isHttp"
              v-model="form.path"
              label="Path (optional)"
              hint="Starts with /"
              persistent-hint
            />
            <v-text-field
              v-model="form.contentType"
              label="Content type (optional)"
            />
            <v-select
              v-model="form.security"
              label="Security"
              :items="SECURITIES"
            />
            <v-combobox
              v-model="form.purposes"
              label="Purposes (IRIs, optional)"
              multiple
              chips
              closable-chips
            />

            <div class="d-flex align-center mt-4 mb-2">
              <span class="text-subtitle-1">Data points</span>
              <v-spacer />
              <v-btn
                size="small"
                prepend-icon="mdi-plus"
                @click="addDataPoint"
              >
                Add data point
              </v-btn>
            </div>
            <div
              v-for="(dp, index) in form.dataPoints"
              :key="index"
              class="d-flex align-start ga-2"
            >
              <v-text-field
                v-model="dp.name"
                label="Name"
                density="compact"
                :error="!DATA_POINT_NAME_RULE.test(dp.name ?? '')"
              />
              <v-text-field
                v-model="dp.address"
                label="Address (e.g. OPC UA node id)"
                density="compact"
                :error="(dp.address ?? '').trim() === ''"
              />
              <v-select
                v-model="dp.valueType"
                label="Type"
                :items="VALUE_TYPES"
                density="compact"
                clearable
              />
              <v-text-field
                v-model="dp.unit"
                label="Unit"
                density="compact"
              />
              <v-checkbox
                v-model="dp.writable"
                label="Writable"
                density="compact"
              />
              <v-btn
                icon="mdi-close"
                size="small"
                variant="text"
                @click="removeDataPoint(index)"
              />
            </div>
          </v-card-text>
          <v-card-actions class="justify-end">
            <v-btn
              variant="text"
              :disabled="saving"
              @click="showDialog = false"
            >
              Cancel
            </v-btn>
            <v-btn
              id="button-save-interface"
              color="primary"
              variant="text"
              :disabled="!formValid || saving"
              @click="onSave"
            >
              Save
            </v-btn>
          </v-card-actions>
        </v-card>
      </v-dialog>

      <confirm-dialog
        :show="showDeleteDialog"
        title="Delete interface"
        :text="`Do you want to delete the interface '${interfaceToDelete}'?`"
        confirm-button-label="Delete"
        @canceled="showDeleteDialog = false"
        @confirmed="onDeleteConfirmed"
      />
    </div>
  </div>
</template>
