<template>
  <div>
    <p class="text-muted mb-3">
      {{ t('services.access.text') }}
    </p>
    <v-progress-linear
      v-if="loading"
      indeterminate
    />
    <v-table
      v-else
      class="slm-stack"
    >
      <thead>
        <tr>
          <th>{{ t('services.access.subject') }}</th>
          <th>{{ t('services.access.type') }}</th>
          <th>{{ t('services.access.level') }}</th>
          <th />
        </tr>
      </thead>
      <tbody>
        <tr
          v-for="grant in grants"
          :key="grant.subject"
        >
          <td :title="grant.subject">
            {{ grant.displayName ?? grant.subject }}
          </td>
          <td :data-label="t('services.access.type')">
            {{ grant.subjectType ? t(`services.access.types.${grant.subjectType}`) : '' }}
          </td>
          <td
            class="access-level"
            :data-label="t('services.access.level')"
          >
            <v-select
              :model-value="grant.accessLevel"
              :items="levels"
              density="compact"
              variant="plain"
              hide-details
              :disabled="saving"
              @update:model-value="level => changeLevel(grant, level)"
            />
          </td>
          <td class="text-right">
            <v-btn
              icon="mdi-delete-outline"
              variant="text"
              size="small"
              :disabled="saving"
              :title="t('services.access.remove', {name: grant.displayName ?? grant.subject})"
              :aria-label="t('services.access.remove', {name: grant.displayName ?? grant.subject})"
              @click="revoke(grant)"
            />
          </td>
        </tr>
      </tbody>
    </v-table>

    <v-row
      class="mt-5"
      dense
      align="center"
    >
      <v-col
        cols="12"
        md="3"
      >
        <v-select
          v-model="newSubjectType"
          :items="subjectTypes"
          :label="t('services.access.type')"
          density="compact"
          hide-details
        />
      </v-col>
      <v-col
        cols="12"
        md="4"
      >
        <v-text-field
          v-model="newSubject"
          :label="subjectLabel"
          density="compact"
          hide-details
        />
      </v-col>
      <v-col
        cols="12"
        md="3"
      >
        <v-select
          v-model="newLevel"
          :items="levels"
          :label="t('services.access.level')"
          density="compact"
          hide-details
        />
      </v-col>
      <v-col
        cols="12"
        md="2"
      >
        <v-btn
          color="primary"
          :disabled="saving || !newSubject.trim()"
          @click="addGrant"
        >
          {{ t('services.access.add') }}
        </v-btn>
      </v-col>
    </v-row>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue';
import { useI18n } from 'vue-i18n';
import { useToast } from '@/utils/toast';
import logRequestError from '@/api/restApiHelper';
import ServiceManagementClient from '@/api/service-management/service-management-client';
import type {
  ServiceInstanceAccessGrant,
  ServiceInstanceAccessLevel,
  ServiceInstanceAccessSubjectType,
} from '@/api/service-management/client';

const props = defineProps<{ serviceInstanceId: string }>();

const { t } = useI18n();
const $toast = useToast();

const levels = (['READ', 'OPERATE', 'OWNER'] as ServiceInstanceAccessLevel[])
  .map(value => ({value, title: t(`services.access.levels.${value}`)}));
const subjectTypes = (['CLIENT', 'USER', 'GROUP'] as ServiceInstanceAccessSubjectType[])
  .map(value => ({value, title: t(`services.access.types.${value}`)}));

const grants = ref<ServiceInstanceAccessGrant[]>([]);
const loading = ref(false);
const saving = ref(false);
const newSubjectType = ref<ServiceInstanceAccessSubjectType>('CLIENT');
const newSubject = ref('');
const newLevel = ref<ServiceInstanceAccessLevel>('READ');

const subjectLabel = computed(() => t(`services.access.hint.${newSubjectType.value}`));

function message(e: unknown): string {
  const response = (e as { response?: { status?: number; data?: { message?: string } } })?.response;
  if (response?.status === 404) {
    return t('services.access.notAllowed');
  }
  return response?.data?.message ?? (e as Error)?.message ?? '';
}

async function load() {
  loading.value = true;
  try {
    const response = await ServiceManagementClient.serviceInstancesApi.getAccessOfServiceInstance(props.serviceInstanceId);
    grants.value = response.data;
  } catch (e) {
    logRequestError(e);
    $toast.error(t('services.access.loadFailed', { reason: message(e) }));
  } finally {
    loading.value = false;
  }
}

async function put(subjectType: ServiceInstanceAccessSubjectType, subject: string, accessLevel: ServiceInstanceAccessLevel) {
  saving.value = true;
  try {
    await ServiceManagementClient.serviceInstancesApi.grantAccessToServiceInstance(props.serviceInstanceId,
      { subjectType, subject, accessLevel });
    return true;
  } catch (e) {
    logRequestError(e);
    $toast.error(t('services.access.changeFailed', { reason: message(e) }));
    return false;
  } finally {
    saving.value = false;
    await load();
  }
}

async function addGrant() {
  if (await put(newSubjectType.value, newSubject.value.trim(), newLevel.value)) {
    newSubject.value = '';
  }
}

function changeLevel(existing: ServiceInstanceAccessGrant, level: ServiceInstanceAccessLevel) {
  // personal subjects are stored as /users/<id>: give the id, which resolves for users and service accounts
  const subject = existing.subjectType === 'GROUP' ? existing.subject : existing.subject.replace(/^\/users\//, '');
  const type: ServiceInstanceAccessSubjectType = existing.subjectType === 'GROUP' ? 'GROUP' : 'USER';
  if (existing.subjectType === 'CLIENT' && existing.displayName) {
    void put('CLIENT', existing.displayName, level);
  } else {
    void put(type, subject, level);
  }
}

async function revoke(existing: ServiceInstanceAccessGrant) {
  saving.value = true;
  try {
    await ServiceManagementClient.serviceInstancesApi.revokeAccessToServiceInstance(props.serviceInstanceId,
      existing.subject);
  } catch (e) {
    logRequestError(e);
    $toast.error(t('services.access.removeFailed', { reason: message(e) }));
  } finally {
    saving.value = false;
    await load();
  }
}

onMounted(load);
watch(() => props.serviceInstanceId, load);
</script>

<style scoped>
.access-level {
  min-width: 150px;
  max-width: 180px;
}

@media (max-width: 767px) {
  .access-level { max-width: none; }
}
</style>
