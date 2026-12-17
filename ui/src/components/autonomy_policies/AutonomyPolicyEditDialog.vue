<template>
  <v-dialog
    :model-value="modelValue"
    max-width="1100"
    scrollable
    persistent
    @update:model-value="emit('update:modelValue', $event)"
  >
    <v-card>
      <v-card-title class="d-flex align-center">
        <span>{{ policy?.policyId ? t(`${prefix}.edit.titleEdit`) : t(`${prefix}.edit.titleCreate`) }}</span>
        <v-spacer />
        <v-switch
          :model-value="jsonMode"
          :label="t(`${prefix}.edit.jsonMode`)"
          color="primary"
          density="compact"
          hide-details
          @update:model-value="toggleJsonMode(!!$event)"
        />
      </v-card-title>
      <v-card-subtitle v-if="policy?.policyId">
        {{ policy.status === 'DRAFT' ? t(`${prefix}.edit.draftHint`) : t(`${prefix}.edit.newVersionHint`) }}
      </v-card-subtitle>

      <v-card-text>
        <v-alert
          v-if="errorMessage"
          type="error"
          variant="tonal"
          class="mb-4"
          closable
          @click:close="errorMessage = ''"
        >
          {{ errorMessage }}
        </v-alert>

        <v-textarea
          v-if="jsonMode"
          v-model="jsonText"
          :label="t(`${prefix}.edit.json`)"
          class="autonomy-policy-json"
          rows="24"
          auto-grow
          spellcheck="false"
        />

        <div v-else>
          <v-row density="compact">
            <v-col
              cols="12"
              md="4"
            >
              <v-text-field
                v-model="spec.name"
                :label="t(`${prefix}.edit.name`)"
                density="compact"
              />
            </v-col>
            <v-col
              cols="12"
              md="8"
            >
              <v-text-field
                v-model="spec.description"
                :label="t(`${prefix}.edit.description`)"
                density="compact"
              />
            </v-col>
          </v-row>

          <div class="text-title-medium mb-2">
            {{ t(`${prefix}.edit.scope`) }}
          </div>
          <v-row density="compact">
            <v-col
              cols="12"
              md="4"
            >
              <v-autocomplete
                v-model="spec.scope!.resourceIds"
                :items="resourceItems"
                :label="t(`${prefix}.edit.resources`)"
                multiple
                chips
                closable-chips
                density="compact"
              />
            </v-col>
            <v-col
              cols="12"
              md="4"
            >
              <v-autocomplete
                v-model="spec.scope!.serviceInstanceIds"
                :items="serviceInstanceItems"
                :label="t(`${prefix}.edit.serviceInstances`)"
                multiple
                chips
                closable-chips
                density="compact"
              />
            </v-col>
            <v-col
              cols="12"
              md="4"
            >
              <v-autocomplete
                v-model="spec.scope!.serviceOfferingIds"
                :items="serviceOfferingItems"
                :label="t(`${prefix}.edit.serviceOfferings`)"
                :hint="t(`${prefix}.edit.serviceOfferingsHint`)"
                persistent-hint
                multiple
                chips
                closable-chips
                density="compact"
              />
            </v-col>
          </v-row>

          <div class="text-title-medium mb-2">
            {{ t(`${prefix}.edit.envelope`) }}
          </div>
          <autonomy-envelope-form v-model="spec.envelope!" />

          <div class="text-title-medium mt-4 mb-2">
            {{ t(`${prefix}.edit.review`) }}
          </div>
          <v-row density="compact">
            <v-col
              cols="12"
              md="3"
            >
              <v-text-field
                v-model="spec.review!.window"
                :label="t(`${prefix}.edit.reviewWindow`)"
                :hint="t(`${prefix}.durationHint`)"
                density="compact"
              />
            </v-col>
            <v-col
              cols="12"
              md="4"
            >
              <v-select
                v-model="spec.review!.onOverdue"
                :items="overdueItems"
                :label="t(`${prefix}.edit.onOverdue`)"
                density="compact"
              />
            </v-col>
            <v-col
              cols="12"
              md="5"
            >
              <v-combobox
                v-model="spec.review!.notifyUserIds"
                :label="t(`${prefix}.edit.notifyUserIds`)"
                :hint="t(`${prefix}.edit.notifyUserIdsHint`)"
                multiple
                chips
                closable-chips
                density="compact"
              />
            </v-col>
          </v-row>
        </div>
      </v-card-text>

      <v-card-actions>
        <v-spacer />
        <v-btn
          variant="text"
          @click="emit('update:modelValue', false)"
        >
          {{ t(`${prefix}.cancel`) }}
        </v-btn>
        <v-btn
          color="primary"
          variant="flat"
          :loading="saving"
          @click="save"
        >
          {{ t(`${prefix}.edit.saveDraft`) }}
        </v-btn>
      </v-card-actions>
    </v-card>
  </v-dialog>
</template>

<script setup lang="ts">
import {computed, ref, watch} from "vue";
import {useI18n} from "vue-i18n";
import type {AutonomyPolicy, AutonomyPolicySpec} from "@/api/service-management/client";
import AutonomyEnvelopeForm from "@/components/autonomy_policies/AutonomyEnvelopeForm.vue";
import {
    completeSpec,
    normalizeSpec,
    requestErrorMessage,
    useAutonomyPoliciesStore,
} from "@/stores/autonomyPoliciesStore";
import {useResourceDevicesStore} from "@/stores/resourceDevicesStore";
import {useServiceInstancesStore} from "@/stores/serviceInstancesStore";
import {useServiceOfferingsStore} from "@/stores/serviceOfferingsStore";

const props = defineProps<{
    modelValue: boolean,
    /** Policy version to edit; null creates a new policy. */
    policy: AutonomyPolicy | null,
}>();
const emit = defineEmits<{
    (e: 'update:modelValue', value: boolean): void,
    (e: 'saved', policy: AutonomyPolicy): void,
}>();

const {t} = useI18n();
const prefix = 'drawer.section.services.autonomyPolicies';
const store = useAutonomyPoliciesStore();
const resourceDevicesStore = useResourceDevicesStore();
const serviceInstancesStore = useServiceInstancesStore();
const serviceOfferingsStore = useServiceOfferingsStore();

const spec = ref<AutonomyPolicySpec>(completeSpec(undefined));
const jsonMode = ref(false);
const jsonText = ref('');
const errorMessage = ref('');
const saving = ref(false);

const resourceItems = computed(() => (resourceDevicesStore.resources ?? []).map(resource => ({
    title: resource.hostname ? `${resource.hostname} (${resource.id})` : resource.id,
    value: resource.id,
})));

const serviceInstanceItems = computed(() => (serviceInstancesStore.services ?? []).map(service => {
    const host = service.resourceId ? resourceDevicesStore.resourceById(service.resourceId)?.hostname : undefined;
    return {
        title: host ? `${service.id} @ ${host}` : service.id,
        value: service.id,
    };
}));

const serviceOfferingItems = computed(() => (serviceOfferingsStore.serviceOfferings ?? []).map(offering => ({
    title: offering.name ? `${offering.name} (${offering.id})` : offering.id,
    value: offering.id,
})));

const overdueItems = computed(() => ['LOWER_TO_PROPOSE_ONLY', 'NOTIFY_ONLY'].map(value => ({
    value,
    title: t(`${prefix}.overdue.${value}`),
})));

watch(() => props.modelValue, open => {
    if (!open) return;
    spec.value = completeSpec(props.policy?.spec);
    jsonMode.value = false;
    jsonText.value = '';
    errorMessage.value = '';
    if ((resourceDevicesStore.resources ?? []).length === 0) {
        resourceDevicesStore.getResourcesFromBackend();
    }
    if ((serviceInstancesStore.services ?? []).length === 0) {
        serviceInstancesStore.getServices();
    }
    if ((serviceOfferingsStore.serviceOfferings ?? []).length === 0) {
        serviceOfferingsStore.getServiceOfferings();
    }
}, {immediate: true});

function parseJson(): AutonomyPolicySpec | null {
    try {
        const parsed = JSON.parse(jsonText.value);
        if (parsed === null || typeof parsed !== 'object' || Array.isArray(parsed)) {
            errorMessage.value = t(`${prefix}.edit.jsonNotAnObject`);
            return null;
        }
        return parsed as AutonomyPolicySpec;
    } catch (e) {
        errorMessage.value = t(`${prefix}.edit.jsonInvalid`, {error: (e as Error).message});
        return null;
    }
}

function toggleJsonMode(on: boolean) {
    errorMessage.value = '';
    if (on) {
        jsonText.value = JSON.stringify(normalizeSpec(spec.value), null, 2);
        jsonMode.value = true;
        return;
    }
    const parsed = parseJson();
    if (parsed) {
        spec.value = completeSpec(parsed);
        jsonMode.value = false;
    }
}

async function save() {
    errorMessage.value = '';
    const source = jsonMode.value ? parseJson() : spec.value;
    if (!source) return;
    saving.value = true;
    try {
        const body = jsonMode.value ? source : normalizeSpec(source);
        const saved = props.policy?.policyId
            ? await store.updateDraft(props.policy.policyId, body)
            : await store.createPolicy(body);
        emit('saved', saved);
        emit('update:modelValue', false);
    } catch (e) {
        errorMessage.value = requestErrorMessage(e);
    } finally {
        saving.value = false;
    }
}
</script>

<style scoped>
.autonomy-policy-json :deep(textarea) {
    font-family: monospace;
    font-size: 0.85rem;
}
</style>
