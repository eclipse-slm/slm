<script setup lang="ts">
import ResourceManagementClient from "@/api/resource-management/resource-management-client";
import {computed, onMounted, ref} from "vue";
import {useI18n} from "vue-i18n";
import {useToast} from "@/utils/toast";
import ProgressCircular from "@/components/base/ProgressCircular.vue";
import ConfirmDialog from "@/components/base/ConfirmDialog.vue";
import logRequestError from "@/api/restApiHelper";
import type {DataPoint, DeviceInterface} from "@/api/resource-management/client";

const $toast = useToast();
const {t} = useI18n();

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

const tableHeaders = computed(() => [
  {title: t('devices.name'), key: "name", width: "18%"},
  {title: t('devices.interfaces.protocol'), key: "protocol", width: "10%"},
  {title: t('devices.interfaces.host'), key: "host", width: "20%"},
  {title: t('devices.port'), key: "port", width: "8%"},
  {title: t('devices.interfaces.path'), key: "path", width: "14%"},
  {title: t('devices.interfaces.security'), key: "security", width: "10%"},
  {title: t('devices.interfaces.dataPoints'), key: "dataPoints", width: "10%"},
  {title: t('devices.actions'), key: "actions", width: "10%", sortable: false},
]);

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
      $toast.error(t('devices.interfaces.loadFailed'));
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
      $toast.info(t('devices.interfaces.saved', {name: body.name}));
      showDialog.value = false;
      load();
    })
    .catch(e => {
      logRequestError(e);
      $toast.error(t('devices.interfaces.saveFailed', {name: body.name, message: e?.response?.data?.message ?? e?.message ?? ""}));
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
      $toast.info(t('devices.interfaces.deleted', {name}));
      load();
    })
    .catch(e => {
      logRequestError(e);
      $toast.error(t('devices.interfaces.deleteFailed', {name}));
    });
}
</script>

<template>
  <div>
    <div v-if="loading">
      <progress-circular />
    </div>

    <div v-else>
      <div class="d-flex flex-wrap align-center ga-3 mb-4">
        <span
          class="text-muted"
          style="flex: 1 1 260px"
        >
          {{ $t('devices.interfaces.intro') }}
        </span>
        <v-btn
          id="button-add-interface"
          color="primary"
          prepend-icon="mdi-plus"
          @click="onAdd"
        >
          {{ $t('devices.interfaces.add') }}
        </v-btn>
      </div>

      <div v-if="interfaces.length === 0">
        {{ $t('devices.interfaces.none') }}
      </div>

      <v-data-table
        v-else
        :headers="tableHeaders"
        :items="interfaces"
        item-key="name"
        hide-default-footer
        items-per-page="-1"
      >
        <template #item.host="{ item }">
          <span>{{ item.host ?? $t('devices.interfaces.deviceAddress') }}</span>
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
        <v-card>
          <v-card-title>{{ isNew ? $t('devices.interfaces.add') : $t('devices.interfaces.edit', {name: form.name}) }}</v-card-title>
          <v-card-text>
            <v-text-field
              v-model="form.name"
              :label="$t('devices.name')"
              :hint="$t('devices.interfaces.nameHint')"
              persistent-hint
              :disabled="!isNew"
              :error="form.name !== '' && !nameValid"
            />
            <v-text-field
              v-model="form.title"
              :label="$t('devices.interfaces.titleOptional')"
            />
            <v-select
              v-model="form.protocol"
              :label="$t('devices.interfaces.protocol')"
              :items="PROTOCOLS"
            />
            <v-text-field
              v-model="form.host"
              :label="$t('devices.interfaces.hostOptional')"
              :hint="$t('devices.interfaces.hostHint')"
              persistent-hint
            />
            <v-text-field
              v-model.number="form.port"
              :label="$t('devices.port')"
              type="number"
              :error="form.port !== undefined && !portValid"
            />
            <v-text-field
              v-if="isHttp"
              v-model="form.path"
              :label="$t('devices.interfaces.pathOptional')"
              :hint="$t('devices.interfaces.pathHint')"
              persistent-hint
            />
            <v-text-field
              v-model="form.contentType"
              :label="$t('devices.interfaces.contentType')"
            />
            <v-select
              v-model="form.security"
              :label="$t('devices.interfaces.security')"
              :items="SECURITIES"
            />
            <v-combobox
              v-model="form.purposes"
              :label="$t('devices.interfaces.purposes')"
              multiple
              chips
              closable-chips
            />

            <div class="d-flex align-center mt-4 mb-2">
              <span class="text-subtitle-1">{{ $t('devices.interfaces.dataPoints') }}</span>
              <v-spacer />
              <v-btn
                size="small"
                prepend-icon="mdi-plus"
                @click="addDataPoint"
              >
                {{ $t('devices.interfaces.addDataPoint') }}
              </v-btn>
            </div>
            <div
              v-for="(dp, index) in form.dataPoints"
              :key="index"
              class="d-flex align-start ga-2"
            >
              <v-text-field
                v-model="dp.name"
                :label="$t('devices.name')"
                density="compact"
                :error="!DATA_POINT_NAME_RULE.test(dp.name ?? '')"
              />
              <v-text-field
                v-model="dp.address"
                :label="$t('devices.interfaces.address')"
                density="compact"
                :error="(dp.address ?? '').trim() === ''"
              />
              <v-select
                v-model="dp.valueType"
                :label="$t('devices.interfaces.valueType')"
                :items="VALUE_TYPES"
                density="compact"
                clearable
              />
              <v-text-field
                v-model="dp.unit"
                :label="$t('devices.interfaces.unit')"
                density="compact"
              />
              <v-checkbox
                v-model="dp.writable"
                :label="$t('devices.interfaces.writable')"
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
              {{ $t('devices.cancel') }}
            </v-btn>
            <v-btn
              id="button-save-interface"
              color="primary"
              variant="text"
              :disabled="!formValid || saving"
              @click="onSave"
            >
              {{ $t('devices.save') }}
            </v-btn>
          </v-card-actions>
        </v-card>
      </v-dialog>

      <confirm-dialog
        :show="showDeleteDialog"
        :title="$t('devices.interfaces.delete')"
        :text="$t('devices.interfaces.deleteText', {name: interfaceToDelete})"
        :confirm-button-label="$t('devices.delete')"
        :cancel-button-label="$t('devices.cancel')"
        @canceled="showDeleteDialog = false"
        @confirmed="onDeleteConfirmed"
      />
    </div>
  </div>
</template>
