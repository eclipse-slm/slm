<template>
  <div class="autonomy-policy-details">
    <v-tabs
      v-model="tab"
      density="compact"
    >
      <v-tab value="rules">
        {{ t('policies.rules') }}
      </v-tab>
      <v-tab value="versions">
        {{ t(`${prefix}.details.versions`) }}
      </v-tab>
      <v-tab value="audit">
        {{ t(`${prefix}.details.audit`) }}
      </v-tab>
      <v-tab value="dryRun">
        {{ t(`${prefix}.details.dryRun`) }}
      </v-tab>
    </v-tabs>

    <v-alert
      v-if="errorMessage"
      type="error"
      class="mt-2"
      closable
      @click:close="errorMessage = ''"
    >
      {{ errorMessage }}
    </v-alert>

    <v-window
      v-model="tab"
      class="mt-4"
    >
      <v-window-item value="rules">
        <autonomy-policy-rules :policy="policy" />
      </v-window-item>

      <v-window-item value="versions">
        <v-data-table
          class="slm-stack"
          :headers="versionHeaders"
          :cell-props="stackedCells"
          :hide-default-footer="versions.length <= 10"
          :items="versions"
          :loading="loading"
          item-value="version"
          density="compact"
        >
          <template #item.status="{ item }">
            <base-status-chip
              :tone="policyStatusTone(item.status)"
              :text="t(`${prefix}.status.${item.status}`)"
            />
          </template>
          <template #item.contentHash="{ item }">
            <code
              class="mono"
              :title="item.contentHash"
            >{{ shortHash(item.contentHash) }}</code>
          </template>
          <template #item.created="{ item }">
            {{ item.createdBy ?? '' }}
            <div class="text-muted">
              {{ formatDateTime(item.createdAt) }}
            </div>
          </template>
          <template #item.approved="{ item }">
            {{ item.approvedBy ?? '' }}
            <div class="text-muted">
              {{ formatDateTime(item.approvedAt) }}
            </div>
          </template>
          <template #item.actions="{ item }">
            <div class="d-flex flex-wrap ga-2 justify-end">
              <v-btn
                v-if="item.status === 'DRAFT'"
                size="small"
                prepend-icon="mdi-pencil"
                @click="emit('edit', item)"
              >
                {{ t(`${prefix}.details.editDraft`) }}
              </v-btn>
              <v-btn
                v-if="item.status === 'DRAFT' && isAdmin"
                size="small"
                color="success"
                prepend-icon="mdi-check-decagram"
                :loading="busy"
                @click="approve(item)"
              >
                {{ t(`${prefix}.details.approve`) }}
              </v-btn>
              <v-btn
                v-if="item.status === 'APPROVED'"
                size="small"
                prepend-icon="mdi-content-copy"
                @click="emit('edit', item)"
              >
                {{ t(`${prefix}.details.newVersion`) }}
              </v-btn>
              <v-btn
                v-if="item.status === 'APPROVED' && isAdmin"
                size="small"
                color="error"
                prepend-icon="mdi-cancel"
                @click="revokeDialog = true"
              >
                {{ t(`${prefix}.details.revoke`) }}
              </v-btn>
            </div>
          </template>
        </v-data-table>
      </v-window-item>

      <v-window-item value="audit">
        <v-data-table
          class="slm-stack"
          :headers="auditHeaders"
          :cell-props="stackedCells"
          :hide-default-footer="audit.length <= 10"
          :items="audit"
          :loading="loading"
          :sort-by="[{key: 'timestamp', order: 'desc'}]"
          item-value="id"
          density="compact"
        >
          <template #item.timestamp="{ item }">
            {{ formatDateTime(item.timestamp) }}
          </template>
          <template #item.action="{ item }">
            {{ t(`${prefix}.audit.actions.${item.action}`) }}
          </template>
          <template #item.changeRequestId="{ item }">
            <router-link
              v-if="item.changeRequestId"
              class="mono"
              :title="item.changeRequestId"
              :to="`/change-requests/${item.changeRequestId}`"
            >
              {{ item.changeRequestId.substring(0, 8) }}
            </router-link>
          </template>
          <template #no-data>
            {{ t(`${prefix}.audit.empty`) }}
          </template>
        </v-data-table>
      </v-window-item>

      <v-window-item value="dryRun">
        <autonomy-policy-dry-run :policy="policy" />
      </v-window-item>
    </v-window>

    <autonomy-reason-dialog
      v-model="revokeDialog"
      :title="t(`${prefix}.details.revokeTitle`, {name: policy.spec?.name ?? ''})"
      :text="t(`${prefix}.details.revokeText`)"
      :confirm-text="t(`${prefix}.details.revoke`)"
      confirm-color="error"
      :busy="busy"
      :error-message="revokeError"
      @confirm="revoke"
    />
  </div>
</template>

<script setup lang="ts">
import {computed, onMounted, ref, watch} from "vue";
import {useI18n} from "vue-i18n";
import type {AutonomyAuditEntry, AutonomyPolicy} from "@/api/service-management/client";
import AutonomyPolicyDryRun from "@/components/autonomy_policies/AutonomyPolicyDryRun.vue";
import AutonomyPolicyRules from "@/components/autonomy_policies/AutonomyPolicyRules.vue";
import AutonomyReasonDialog from "@/components/autonomy_policies/AutonomyReasonDialog.vue";
import {requestErrorMessage, useAutonomyPoliciesStore} from "@/stores/autonomyPoliciesStore";
import {policyStatusTone, shortHash} from "@/components/autonomy_policies/autonomyPolicyFormat";
import {formatDateTime} from "@/utils/dateUtils";
import {stackedCells} from "@/utils/stackedCells";
import {useToast} from "@/utils/toast";

const props = defineProps<{
    /** Latest version of the policy (as listed). */
    policy: AutonomyPolicy,
    isAdmin: boolean,
}>();
const emit = defineEmits<{
    (e: 'edit', version: AutonomyPolicy): void,
}>();

const {t} = useI18n();
const prefix = 'drawer.section.services.autonomyPolicies';
const store = useAutonomyPoliciesStore();

const $toast = useToast();
const tab = ref('rules');
const versions = ref<AutonomyPolicy[]>([]);
const audit = ref<AutonomyAuditEntry[]>([]);
const loading = ref(false);
const busy = ref(false);
const errorMessage = ref('');
const revokeDialog = ref(false);
const revokeError = ref('');

const versionHeaders = computed(() => {
    const col = (key: string) => t(`${prefix}.details.column.${key}`);
    return [
        {title: col('version'), key: 'version'},
        {title: col('status'), key: 'status'},
        {title: col('contentHash'), key: 'contentHash', sortable: false},
        {title: col('created'), key: 'created', sortable: false},
        {title: col('approved'), key: 'approved', sortable: false},
        {title: '', key: 'actions', sortable: false, align: 'end' as const},
    ];
});

const auditHeaders = computed(() => {
    const col = (key: string) => t(`${prefix}.audit.column.${key}`);
    return [
        {title: col('timestamp'), key: 'timestamp'},
        {title: col('action'), key: 'action'},
        {title: col('actor'), key: 'actor'},
        {title: col('version'), key: 'policyVersion'},
        {title: col('changeRequestId'), key: 'changeRequestId'},
        {title: col('details'), key: 'details', sortable: false},
    ];
});

async function load() {
    if (!props.policy.policyId) return;
    loading.value = true;
    try {
        const [loadedVersions, loadedAudit] = await Promise.all([
            store.getVersions(props.policy.policyId),
            store.getAudit(props.policy.policyId),
        ]);
        versions.value = [...loadedVersions].sort((a, b) => (b.version ?? 0) - (a.version ?? 0));
        audit.value = loadedAudit;
    } catch (e) {
        errorMessage.value = requestErrorMessage(e);
    } finally {
        loading.value = false;
    }
}

async function approve(version: AutonomyPolicy) {
    errorMessage.value = '';
    busy.value = true;
    try {
        await store.approve(version.policyId!, version.version!, version.contentHash!);
        $toast.success(t(`${prefix}.details.approved`, {version: version.version}));
    } catch (e) {
        errorMessage.value = requestErrorMessage(e);
    } finally {
        busy.value = false;
    }
}

async function revoke(reason: string) {
    revokeError.value = '';
    busy.value = true;
    try {
        await store.revoke(props.policy.policyId!, reason);
        revokeDialog.value = false;
        $toast.success(t(`${prefix}.details.revoked`));
    } catch (e) {
        revokeError.value = requestErrorMessage(e);
    } finally {
        busy.value = false;
    }
}

onMounted(load);
// The list is reloaded after every change; reload the details with it
watch(() => [props.policy.version, props.policy.status, props.policy.contentHash, store.levels[props.policy.policyId ?? '']], load);

defineExpose({reload: load});
</script>
