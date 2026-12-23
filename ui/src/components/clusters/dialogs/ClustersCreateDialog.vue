<template>
  <v-dialog
    :model-value="show"
    width="620"
    scrollable
    @update:model-value="value => { if (!value) emit('canceled') }"
  >
    <v-card class="pa-6">
      <h2>{{ $t('devices.clusters.add') }}</h2>
      <div class="slm-bulk-form slm-cluster-form">
        <v-btn-toggle
          v-model="mode"
          mandatory
          color="secondary"
          variant="outlined"
          divided
        >
          <v-btn
            id="resource-create-button-create-new"
            value="new"
          >
            {{ $t('devices.clusters.createNew') }}
          </v-btn>
          <v-btn
            id="resource-create-button-add-existing"
            value="existing"
          >
            {{ $t('devices.clusters.addExisting') }}
          </v-btn>
        </v-btn-toggle>
        <p class="text-muted">
          {{ $t(mode === 'new' ? 'devices.clusters.createNewText' : 'devices.clusters.addExistingText') }}
        </p>
        <v-alert
          v-if="loaded && types.length === 0"
          type="info"
        >
          {{ $t(isAdmin ? 'devices.clusters.noTypesAdmin' : 'devices.clusters.noTypesUser') }}
          <template
            v-if="isAdmin"
            #append
          >
            <v-btn to="/admin/capabilities">
              {{ $t('devices.clusters.openCapabilities') }}
            </v-btn>
          </template>
        </v-alert>
        <div id="resource-create-select-cluster-type">
          <v-select
            v-model="typeId"
            :items="types"
            item-title="name"
            item-value="id"
            :label="$t('devices.clusters.clusterType')"
            :no-data-text="$t('devices.clusters.noTypes')"
          />
        </div>

        <template v-if="mode === 'new'">
          <DeviceSelect
            v-for="memberType in type?.clusterMemberTypes"
            :key="memberType.name"
            v-model="members[memberType.name!]"
            class="resource-create-row-cluster-type-option"
            :label="memberType.prettyName"
            multiple
            :item-disabled="device => !!device.clusterMember || isUsedInOtherRole(device.id!, memberType.name!)"
            :messages="$t('devices.clusters.minimum', {count: memberType.minNumber ?? 0}, memberType.minNumber ?? 0)"
          />
        </template>
        <template v-else>
          <template
            v-for="parameter in parameters"
            :key="parameter.name"
          >
            <v-text-field
              v-if="!isFile(parameter)"
              v-model="values[parameter.name!]"
              :label="parameter.prettyName"
              :hint="parameter.description"
              persistent-hint
              clearable
            />
            <template v-else>
              <v-file-input
                accept=".yml,.yaml"
                :label="parameter.prettyName"
                :hint="parameter.description"
                persistent-hint
                @update:model-value="file => readFile(parameter.name!, file)"
              />
              <v-textarea
                v-model="values[parameter.name!]"
                class="font-mono"
                rows="6"
                :label="$t('devices.clusters.fileContent')"
              />
            </template>
          </template>
        </template>
        <v-alert
          v-if="error"
          type="error"
        >
          {{ error }}
        </v-alert>
      </div>
      <div class="slm-dialog-actions">
        <base-blocked-hint :show="!valid && types.length > 0" />
        <v-btn @click="emit('canceled')">
          {{ $t('devices.cancel') }}
        </v-btn>
        <v-btn
          id="resource-create-button-create-cluster"
          color="primary"
          :disabled="!valid"
          :loading="saving"
          @click="submit"
        >
          {{ $t(mode === 'new' ? 'devices.clusters.create' : 'devices.clusters.addExistingButton') }}
        </v-btn>
      </div>
    </v-card>
  </v-dialog>
</template>

<script setup lang="ts">
/** Installs a cluster on devices, or adds one that already runs. */
import {computed, ref, watch} from 'vue';
import {useI18n} from 'vue-i18n';
import type {ActionConfigParameter} from '@/api/resource-management/client';
import ResourceManagementClient from '@/api/resource-management/resource-management-client';
import DeviceSelect from '@/components/resources/DeviceSelect.vue';
import {useGatedResourceJobsStore} from '@/stores/gatedResourceJobsStore';
import {useResourceClustersStore} from '@/stores/resourceClustersStore';
import {useUserStore} from '@/stores/userStore';
import ApiState from '@/api/apiState';
import {requestErrorText} from '@/utils/bulkRun';
import {useToast} from '@/utils/toast';

const props = defineProps<{show: boolean}>();
const emit = defineEmits<{canceled: []}>();

const {t} = useI18n();
const $toast = useToast();
const store = useResourceClustersStore();
const userStore = useUserStore();
const isAdmin = computed(() => userStore.userRoles.includes('slm-admin'));
const loaded = computed(() => store.apiState === ApiState.LOADED);
const mode = ref<'new' | 'existing'>('new');
const typeId = ref<string>();
const members = ref<Record<string, string[]>>({});
const values = ref<Record<string, string>>({});
const saving = ref(false);
const error = ref('');

const types = computed(() => mode.value === 'new' ? store.availableClusterTypes
  : store.availableClusterTypes.filter(({actions}) => actions?.INSTALL?.skipable));
const type = computed(() => types.value.find(({id}) => id === typeId.value));
const parameters = computed<ActionConfigParameter[]>(() => type.value?.actions?.INSTALL?.configParameters ?? []);
const isFile = ({valueType}: ActionConfigParameter) => valueType === 'FILE' || valueType === 'KUBE_CONF';

const valid = computed(() => !!type.value && (mode.value === 'new'
  ? (type.value.clusterMemberTypes ?? []).every(({name, minNumber}) => (members.value[name!]?.length ?? 0) >= (minNumber ?? 0))
  : parameters.value.every(parameter => !isFile(parameter) || !!values.value[parameter.name!]?.trim())));

/** A device can have only one role in the cluster. */
const isUsedInOtherRole = (id: string, role: string) =>
  Object.entries(members.value).some(([name, ids]) => name !== role && ids.includes(id));

watch([() => props.show, mode], ([show], [wasShown]) => {
  if (show && !wasShown) {
    mode.value = 'new';
  }
  typeId.value = undefined;
});
watch(typeId, () => {
  members.value = Object.fromEntries((type.value?.clusterMemberTypes ?? []).map(({name}) => [name, []]));
  values.value = {};
  error.value = '';
});

async function readFile(name: string, file: File | File[] | null) {
  const selected = Array.isArray(file) ? file[0] : file;
  if (selected) {
    values.value[name] = await selected.text();
  }
}

async function submit() {
  saving.value = true;
  error.value = '';
  const isNew = mode.value === 'new';
  try {
    const response = await ResourceManagementClient.clusterApi.createClusterResource({
      clusterTypeId: typeId.value,
      skipInstall: !isNew,
      clusterMembers: isNew
        ? Object.fromEntries(Object.entries(members.value).flatMap(([role, ids]) => ids.map(id => [id, role]))) : {},
      configParameterValues: isNew ? {} : values.value,
    });
    if (!useGatedResourceJobsStore().noticeIfWaiting(response)) {
      $toast.info(t(isNew ? 'devices.clusters.createStarted' : 'devices.clusters.added'));
    }
    void store.getCluster();
    emit('canceled');
  } catch (e) {
    error.value = requestErrorText(e);
  } finally {
    saving.value = false;
  }
}
</script>

<style lang="scss">
.slm-cluster-form {
  overflow-y: auto;
}
</style>
