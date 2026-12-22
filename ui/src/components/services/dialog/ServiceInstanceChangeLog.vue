<template>
  <div class="pa-2">
    <div class="d-flex align-center mb-2">
      <span class="text-body-2 mr-4">{{ total }} entries</span>
      <v-btn
        size="small"
        variant="tonal"
        :loading="verifying"
        data-testid="change-log-verify"
        @click="onVerify"
      >
        Verify chain
      </v-btn>
      <v-chip
        v-if="chainValid !== null"
        class="ml-3"
        size="small"
        :color="chainValid ? 'success' : 'error'"
        data-testid="change-log-chain"
      >
        {{ chainValid ? 'Chain intact' : 'Chain broken' }}
      </v-chip>
    </div>

    <v-alert
      v-if="error"
      type="error"
      variant="tonal"
      density="compact"
      data-testid="change-log-error"
    >
      {{ error }}
    </v-alert>

    <v-table
      v-else-if="entries.length > 0"
      density="compact"
    >
      <thead>
        <tr>
          <th class="text-left">
            #
          </th>
          <th class="text-left">
            Time
          </th>
          <th class="text-left">
            Action
          </th>
          <th class="text-left">
            By
          </th>
          <th class="text-left">
            Version
          </th>
          <th class="text-left">
            Summary
          </th>
        </tr>
      </thead>
      <tbody>
        <tr
          v-for="stored in entries"
          :key="stored.sequence"
        >
          <td>{{ stored.sequence }}</td>
          <td>{{ moment(String(stored.receivedAt)).format('DD.MM.YYYY HH:mm:ss') }}</td>
          <td>
            <v-chip
              size="x-small"
              :color="actionColor(stored)"
            >
              {{ stored.entry?.action }}
            </v-chip>
          </td>
          <td>{{ actorLabel(stored) }}</td>
          <td>{{ versionChange(stored) }}</td>
          <td>{{ stored.entry?.summary }}</td>
        </tr>
      </tbody>
    </v-table>
    <div
      v-else-if="!loading"
      class="text-body-2"
    >
      No entries.
    </div>

    <div class="mt-2">
      <v-progress-circular
        v-if="loading"
        indeterminate
        size="20"
      />
      <v-btn
        v-if="nextCursor !== null && !loading"
        size="small"
        variant="text"
        data-testid="change-log-more"
        @click="loadMore"
      >
        Load older entries
      </v-btn>
    </div>
  </div>
</template>

<script setup lang="ts">
import {onMounted, ref, watch} from "vue";
import moment from "moment";
import type {StoredChangeLogEntry} from "@/api/service-management/client";
import {actionColor, actorLabel, loadChangeLogPage, versionChange, verifyChangeLog} from "@/utils/changeLog";
import {requestErrorMessage} from "@/stores/autonomyPoliciesStore";

const props = defineProps<{ serviceInstanceId: string }>();

const entries = ref<StoredChangeLogEntry[]>([]);
const total = ref(0);
const nextCursor = ref<number | null>(null);
const loading = ref(false);
const error = ref<string | null>(null);
const verifying = ref(false);
const chainValid = ref<boolean | null>(null);

async function load(cursor: number | null) {
    loading.value = true;
    error.value = null;
    try {
        const page = await loadChangeLogPage(props.serviceInstanceId, cursor);
        entries.value = cursor === null ? page.entries : [...entries.value, ...page.entries];
        total.value = page.total;
        nextCursor.value = page.nextCursor;
    } catch (e) {
        error.value = `Loading the change log failed: ${requestErrorMessage(e)}`;
    } finally {
        loading.value = false;
    }
}

function loadMore() {
    void load(nextCursor.value);
}

async function onVerify() {
    verifying.value = true;
    try {
        chainValid.value = await verifyChangeLog(props.serviceInstanceId);
    } catch (e) {
        error.value = `Verifying the change log failed: ${requestErrorMessage(e)}`;
    } finally {
        verifying.value = false;
    }
}

onMounted(() => load(null));
watch(() => props.serviceInstanceId, () => {
    chainValid.value = null;
    void load(null);
});
</script>
