<template>
  <div class="autonomy-policy-dry-run">
    <div class="text-muted mb-4">
      {{ t(`${prefix}.dryRun.hint`) }}
    </div>
    <v-row density="compact">
      <v-col
        cols="12"
        md="3"
      >
        <v-select
          v-model="targetKind"
          :items="targetKindItems"
          :label="t(`${prefix}.dryRun.targetKind`)"
          density="compact"
        />
      </v-col>
      <v-col
        cols="12"
        md="6"
      >
        <DeviceSelect
          v-if="targetKind === 'resource'"
          v-model="targetId"
          :label="t(`${prefix}.dryRun.targetKinds.resource`)"
          density="compact"
        />
        <v-combobox
          v-else
          v-model="targetId"
          :items="instanceItems"
          :return-object="false"
          :label="t(`${prefix}.dryRun.target`)"
          density="compact"
        />
      </v-col>
      <v-col
        cols="12"
        md="3"
      >
        <v-text-field
          v-model.number="riskClass"
          :label="t(`${prefix}.dryRun.riskClass`)"
          type="number"
          min="0"
          density="compact"
        />
      </v-col>
      <v-col
        cols="12"
        md="3"
      >
        <v-select
          v-model="action"
          :items="actionItems"
          :label="t(`${prefix}.dryRun.action`)"
          density="compact"
        />
      </v-col>
    </v-row>

    <v-row
      v-for="(change, index) in changes"
      :key="`change-${index}`"
      density="compact"
      align="center"
    >
      <v-col
        cols="12"
        md="4"
      >
        <v-text-field
          v-model="change.key"
          :label="t(`${prefix}.envelope.key`)"
          density="compact"
          hide-details
        />
      </v-col>
      <v-col
        cols="5"
        md="3"
      >
        <v-text-field
          v-model="change.oldValue"
          :label="t(`${prefix}.dryRun.oldValue`)"
          density="compact"
          hide-details
        />
      </v-col>
      <v-col
        cols="5"
        md="3"
      >
        <v-text-field
          v-model="change.newValue"
          :label="t(`${prefix}.dryRun.newValue`)"
          density="compact"
          hide-details
        />
      </v-col>
      <v-col cols="2">
        <v-btn
          icon="mdi-delete"
          variant="text"
          size="small"
          :disabled="changes.length === 1"
          :aria-label="t(`${prefix}.remove`)"
          @click="changes.splice(index, 1)"
        />
      </v-col>
    </v-row>
    <v-btn
      class="mt-2"
      size="small"
      prepend-icon="mdi-plus"
      @click="changes.push({key: '', oldValue: '', newValue: ''})"
    >
      {{ t(`${prefix}.dryRun.addChange`) }}
    </v-btn>

    <div class="text-title-small mt-4">
      {{ t(`${prefix}.dryRun.evidence`) }}
    </div>
    <v-row
      v-for="(item, index) in evidence"
      :key="`evidence-${index}`"
      density="compact"
      align="center"
    >
      <v-col
        cols="12"
        md="3"
      >
        <v-text-field
          v-model="item.type"
          :label="t(`${prefix}.envelope.evidenceType`)"
          density="compact"
          hide-details
        />
      </v-col>
      <v-col
        cols="12"
        md="3"
      >
        <v-text-field
          v-model="item.status"
          :label="t(`${prefix}.envelope.evidenceStatus`)"
          density="compact"
          hide-details
        />
      </v-col>
      <v-col
        cols="10"
        md="4"
      >
        <v-text-field
          v-model="item.ref"
          :label="t(`${prefix}.dryRun.evidenceRef`)"
          density="compact"
          hide-details
        />
      </v-col>
      <v-col cols="2">
        <v-btn
          icon="mdi-delete"
          variant="text"
          size="small"
          :aria-label="t(`${prefix}.remove`)"
          @click="evidence.splice(index, 1)"
        />
      </v-col>
    </v-row>
    <div class="d-flex mt-2">
      <v-btn
        size="small"
        prepend-icon="mdi-plus"
        @click="evidence.push({type: '', status: '', ref: ''})"
      >
        {{ t(`${prefix}.dryRun.addEvidence`) }}
      </v-btn>
      <v-spacer />
      <v-btn
        color="primary"
        prepend-icon="mdi-flask-outline"
        :loading="evaluating"
        :disabled="!targetId"
        @click="evaluate"
      >
        {{ t(`${prefix}.dryRun.evaluate`) }}
      </v-btn>
    </div>

    <v-alert
      v-if="errorMessage"
      type="error"
      class="mt-4"
    >
      {{ errorMessage }}
    </v-alert>

    <v-alert
      v-if="result"
      :type="decisionAlertType(result.decision)"
      class="mt-4"
    >
      <div class="font-weight-bold">
        {{ t(`${prefix}.decision.${result.decision ?? 'ABSTAIN'}`) }}
      </div>
      <div
        v-if="result.policyId"
        class="text-muted"
      >
        {{ t(`${prefix}.dryRun.evaluatedBy`, {version: result.policyVersion ?? '-', level: result.autonomyLevel ? t(`${prefix}.level.${result.autonomyLevel}`) : '-'}) }}
      </div>
      <ul
        v-if="(result.reasons ?? []).length > 0"
        class="ml-4 mt-2"
      >
        <li
          v-for="(reason, index) in result.reasons"
          :key="index"
        >
          {{ reason }}
        </li>
      </ul>
    </v-alert>
  </div>
</template>

<script setup lang="ts">
import {computed, ref, watch} from "vue";
import {useI18n} from "vue-i18n";
import type {AutonomyDecision, AutonomyEvaluation, AutonomyPolicy, Change, Evidence} from "@/api/service-management/client";
import {usePolicyNames} from "@/components/autonomy_policies/usePolicyNames";
import DeviceSelect from "@/components/resources/DeviceSelect.vue";
import {FIRMWARE_KEY, requestErrorMessage, useAutonomyPoliciesStore} from "@/stores/autonomyPoliciesStore";
import {useServiceInstancesStore} from "@/stores/serviceInstancesStore";

const props = defineProps<{ policy: AutonomyPolicy }>();

const {t} = useI18n();
const prefix = 'drawer.section.services.autonomyPolicies';
const actionItems = computed(() => ['UPDATE', 'DEPLOY', 'UNDEPLOY', 'ROLLOUT', 'FIRMWARE_UPDATE']
    .map(value => ({value, title: t(`changes.action.${value}`)})));
const store = useAutonomyPoliciesStore();
const {instanceName} = usePolicyNames();
const serviceInstancesStore = useServiceInstancesStore();

type TargetKind = 'resource' | 'serviceInstance';

const targetKind = ref<TargetKind>('resource');
const targetId = ref<string | null>(null);
const riskClass = ref<number | string>(0);
const action = ref<string>('UPDATE');
const changes = ref<Change[]>([{key: '', oldValue: '', newValue: ''}]);
const evidence = ref<Evidence[]>([]);
const result = ref<AutonomyEvaluation | null>(null);
const errorMessage = ref('');
const evaluating = ref(false);

const targetKindItems = computed(() => (['resource', 'serviceInstance'] as TargetKind[]).map(value => ({
    value,
    title: t(`${prefix}.dryRun.targetKinds.${value}`),
})));

/** Suggest the instances in the scope of the policy; any other id can be typed in. */
const instanceItems = computed(() => {
    const scope = props.policy.spec?.scope;
    // listed instances and the known instances of the listed offerings (the SLM resolves the offering of an instance)
    const offerings = scope?.serviceOfferingIds ?? [];
    const ofOfferings = (serviceInstancesStore.services ?? [])
        .filter(instance => instance.serviceOfferingId && offerings.includes(instance.serviceOfferingId))
        .map(instance => instance.id);
    return [...new Set([...(scope?.serviceInstanceIds ?? []), ...ofOfferings])].map(id => ({value: id, title: instanceName(id)}));
});

// Start with a device of the policy, any other can be chosen
watch(targetKind, kind => {
    targetId.value = kind === 'resource' ? props.policy.spec?.scope?.resourceIds?.[0] ?? null : null;
}, {immediate: true});

watch(action, value => {
    if (value === 'FIRMWARE_UPDATE' && changes.value.every(change => !change.key)) {
        changes.value = [{key: FIRMWARE_KEY, oldValue: '', newValue: ''}];
    }
});

function decisionAlertType(decision: AutonomyDecision | undefined): 'success' | 'warning' | 'info' {
    switch (decision) {
        case 'AUTO_APPROVE':
            return 'success';
        case 'REQUIRE_HUMAN':
            return 'warning';
        default:
            return 'info';
    }
}

async function evaluate() {
    errorMessage.value = '';
    result.value = null;
    evaluating.value = true;
    try {
        const risk = riskClass.value === '' ? undefined : Number(riskClass.value);
        result.value = await store.evaluate({
            targetResourceId: targetKind.value === 'resource' ? targetId.value ?? undefined : undefined,
            targetServiceInstanceId: targetKind.value === 'serviceInstance' ? targetId.value ?? undefined : undefined,
            riskClass: risk,
            action: action.value,
            changes: changes.value
                .filter(change => (change.key ?? '').trim() !== '')
                .map(change => ({key: change.key!.trim(), oldValue: change.oldValue || undefined, newValue: change.newValue || undefined})),
            evidence: evidence.value
                .filter(item => (item.type ?? '').trim() !== '')
                .map(item => ({type: item.type!.trim(), status: item.status?.trim() || undefined, ref: item.ref?.trim() || undefined})),
        });
    } catch (e) {
        errorMessage.value = requestErrorMessage(e);
    } finally {
        evaluating.value = false;
    }
}
</script>
