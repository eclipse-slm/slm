<template>
  <div>
    <div class="d-flex flex-wrap align-center ga-3 mb-2">
      <span class="text-muted">{{ t('services.log.count', {n: total}) }}</span>
      <v-btn
        size="small"
        :loading="verifying"
        data-testid="change-log-verify"
        @click="onVerify"
      >
        {{ t('services.log.verify') }}
      </v-btn>
      <base-status-chip
        v-if="chainValid !== null"
        :tone="chainValid ? 'success' : 'error'"
        :text="t(chainValid ? 'services.log.intact' : 'services.log.broken')"
        data-testid="change-log-chain"
      />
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
          <th>#</th>
          <th>{{ t('services.history.time') }}</th>
          <th>{{ t('services.history.action') }}</th>
          <th>{{ t('services.history.by') }}</th>
          <th>{{ t('services.history.version') }}</th>
          <th>{{ t('services.history.summary') }}</th>
        </tr>
      </thead>
      <tbody>
        <tr
          v-for="stored in entries"
          :key="stored.sequence"
        >
          <td>{{ stored.sequence }}</td>
          <td>{{ formatDateTime(stored.receivedAt) }}</td>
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
      class="text-muted"
    >
      {{ t('services.noEntries') }}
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
        {{ t('services.log.older') }}
      </v-btn>
    </div>
  </div>
</template>

<script setup lang="ts">
import {onMounted, ref, watch} from "vue";
import {useI18n} from "vue-i18n";
import type {StoredChangeLogEntry} from "@/api/service-management/client";
import {formatDateTime} from "@/utils/dateUtils";
import {actionColor, actorLabel, loadChangeLogPage, versionChange, verifyChangeLog} from "@/utils/changeLog";
import {requestErrorMessage} from "@/stores/autonomyPoliciesStore";

const props = defineProps<{ serviceInstanceId: string }>();

const {t} = useI18n();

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
        error.value = t('services.log.loadFailed', {reason: requestErrorMessage(e)});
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
        error.value = t('services.log.verifyFailed', {reason: requestErrorMessage(e)});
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
