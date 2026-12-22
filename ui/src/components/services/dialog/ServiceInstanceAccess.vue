<template>
  <div class="pa-2">
    <p class="text-body-2 mb-2">
      Who may access this service instance. READ: see it; OPERATE: also update, roll back, undeploy and propose
      change requests; OWNER: also change its groups and who has access. Changing access needs owner access.
    </p>
    <v-progress-linear
      v-if="loading"
      indeterminate
    />
    <v-table
      v-else
      density="compact"
    >
      <thead>
        <tr>
          <th>Subject</th>
          <th>Type</th>
          <th>Access</th>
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
          <td>{{ grant.subjectType }}</td>
          <td style="max-width: 160px">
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
              icon="mdi-delete"
              variant="text"
              size="small"
              :disabled="saving"
              :title="`Remove access of ${grant.displayName ?? grant.subject}`"
              @click="revoke(grant)"
            />
          </td>
        </tr>
      </tbody>
    </v-table>

    <v-row
      class="mt-2"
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
          label="Type"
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
          label="Access"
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
          Add
        </v-btn>
      </v-col>
    </v-row>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue';
import { useToast } from '@/utils/toast';
import logRequestError from '@/api/restApiHelper';
import ServiceManagementClient from '@/api/service-management/service-management-client';
import type {
  ServiceInstanceAccessGrant,
  ServiceInstanceAccessLevel,
  ServiceInstanceAccessSubjectType,
} from '@/api/service-management/client';

const props = defineProps<{ serviceInstanceId: string }>();

const $toast = useToast();

const levels: ServiceInstanceAccessLevel[] = ['READ', 'OPERATE', 'OWNER'];
const subjectTypes: ServiceInstanceAccessSubjectType[] = ['CLIENT', 'USER', 'GROUP'];

const grants = ref<ServiceInstanceAccessGrant[]>([]);
const loading = ref(false);
const saving = ref(false);
const newSubjectType = ref<ServiceInstanceAccessSubjectType>('CLIENT');
const newSubject = ref('');
const newLevel = ref<ServiceInstanceAccessLevel>('READ');

const subjectLabel = computed(() => ({
  CLIENT: 'Client id (e.g. agent or slm-service-<instance id>)',
  USER: 'User name or id',
  GROUP: 'Group path (e.g. /userGroups/team-a)',
}[newSubjectType.value]));

function message(e: unknown): string {
  const response = (e as { response?: { status?: number; data?: { message?: string } } })?.response;
  if (response?.status === 404) {
    return 'not allowed (owner access needed) or not found';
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
    $toast.error(`Failed to load the access of the service instance: ${message(e)}`);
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
    $toast.error(`Failed to change access: ${message(e)}`);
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
    $toast.error(`Failed to remove access: ${message(e)}`);
  } finally {
    saving.value = false;
    await load();
  }
}

onMounted(load);
watch(() => props.serviceInstanceId, load);
</script>
