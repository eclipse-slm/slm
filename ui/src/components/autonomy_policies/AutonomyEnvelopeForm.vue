<template>
  <div class="autonomy-envelope-form">
    <v-row density="compact">
      <v-col
        cols="12"
        md="3"
      >
        <v-text-field
          v-model.number="envelope.maxRiskClass"
          :label="t(`${prefix}.envelope.maxRiskClass`)"
          :hint="t(`${prefix}.envelope.maxRiskClassHint`)"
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
          v-model="envelope.allowedActions"
          :items="actionItems"
          :label="t(`${prefix}.envelope.allowedActions`)"
          :hint="t(`${prefix}.envelope.allowedActionsHint`)"
          multiple
          chips
          closable-chips
          density="compact"
          @update:model-value="addFirmwareLimit"
        />
      </v-col>
      <v-col
        cols="12"
        md="3"
      >
        <v-text-field
          v-model.number="rateLimit.maxChanges"
          :label="t(`${prefix}.envelope.maxChanges`)"
          type="number"
          min="0"
          density="compact"
        />
      </v-col>
      <v-col
        cols="12"
        md="3"
      >
        <v-text-field
          v-model="rateLimit.window"
          :label="t(`${prefix}.envelope.window`)"
          :hint="t(`${prefix}.durationHint`)"
          density="compact"
        />
      </v-col>
      <v-col
        cols="12"
        md="3"
      >
        <v-text-field
          v-model.number="envelope.maxTargets"
          :label="t(`${prefix}.envelope.maxTargets`)"
          :hint="t(`${prefix}.envelope.maxTargetsHint`)"
          type="number"
          min="1"
          clearable
          density="compact"
        />
      </v-col>
      <v-col
        cols="12"
        md="3"
      >
        <v-switch
          v-model="envelope.allowStacking"
          :label="t(`${prefix}.envelope.allowStacking`)"
          color="primary"
          density="compact"
          hide-details
        />
      </v-col>
    </v-row>

    <div class="text-title-small mt-2">
      {{ t(`${prefix}.envelope.allowedChanges`) }}
    </div>
    <v-row
      v-for="(change, index) in allowedChanges"
      :key="`change-${index}`"
      density="compact"
      align="center"
    >
      <v-col
        cols="12"
        md="3"
      >
        <v-text-field
          v-model="change.key"
          :label="t(`${prefix}.envelope.key`)"
          density="compact"
          hide-details
        />
      </v-col>
      <v-col
        v-if="isFirmwareChange(change)"
        cols="12"
        md="6"
      >
        <v-select
          v-model="change.maxVersionJump"
          :items="versionJumpItems"
          :label="t(`${prefix}.envelope.maxVersionJump`)"
          :hint="t(`${prefix}.envelope.maxVersionJumpHint`)"
          persistent-hint
          density="compact"
        />
      </v-col>
      <v-col
        v-if="!isFirmwareChange(change)"
        cols="4"
        md="2"
      >
        <v-text-field
          v-model.number="change.min"
          :label="t(`${prefix}.envelope.min`)"
          type="number"
          density="compact"
          hide-details
        />
      </v-col>
      <v-col
        v-if="!isFirmwareChange(change)"
        cols="4"
        md="2"
      >
        <v-text-field
          v-model.number="change.max"
          :label="t(`${prefix}.envelope.max`)"
          type="number"
          density="compact"
          hide-details
        />
      </v-col>
      <v-col
        v-if="!isFirmwareChange(change)"
        cols="4"
        md="2"
      >
        <v-text-field
          v-model.number="change.maxStep"
          :label="t(`${prefix}.envelope.maxStep`)"
          type="number"
          min="0"
          density="compact"
          hide-details
        />
      </v-col>
      <v-col
        cols="10"
        md="2"
      >
        <v-combobox
          v-model="change.allowedValues"
          :label="t(`${prefix}.envelope.allowedValues`)"
          multiple
          chips
          closable-chips
          density="compact"
          hide-details
        />
      </v-col>
      <v-col
        cols="2"
        md="1"
      >
        <v-btn
          icon="mdi-delete"
          variant="text"
          size="small"
          :aria-label="t(`${prefix}.remove`)"
          @click="allowedChanges.splice(index, 1)"
        />
      </v-col>
    </v-row>
    <v-btn
      class="mt-2"
      size="small"
      prepend-icon="mdi-plus"
      @click="allowedChanges.push({key: '', allowedValues: []})"
    >
      {{ t(`${prefix}.envelope.addAllowedChange`) }}
    </v-btn>

    <div class="text-title-small mt-4">
      {{ t(`${prefix}.envelope.requiredEvidence`) }}
    </div>
    <v-row
      v-for="(evidence, index) in requiredEvidence"
      :key="`evidence-${index}`"
      density="compact"
      align="center"
    >
      <v-col
        cols="5"
        md="4"
      >
        <v-text-field
          v-model="evidence.type"
          :label="t(`${prefix}.envelope.evidenceType`)"
          density="compact"
          hide-details
        />
      </v-col>
      <v-col
        cols="5"
        md="3"
      >
        <v-text-field
          v-model="evidence.status"
          :label="t(`${prefix}.envelope.evidenceStatus`)"
          density="compact"
          hide-details
        />
      </v-col>
      <v-col
        cols="10"
        md="3"
      >
        <v-checkbox
          v-model="evidence.acceptRequesterEvidence"
          :label="t(`${prefix}.envelope.acceptRequesterEvidence`)"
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
          @click="requiredEvidence.splice(index, 1)"
        />
      </v-col>
    </v-row>
    <v-btn
      class="mt-2"
      size="small"
      prepend-icon="mdi-plus"
      @click="requiredEvidence.push({type: '', status: ''})"
    >
      {{ t(`${prefix}.envelope.addRequiredEvidence`) }}
    </v-btn>
  </div>
</template>

<script setup lang="ts">
import {computed} from "vue";
import {useI18n} from "vue-i18n";
import type {AllowedChange, Envelope, RateLimit, RequiredEvidence} from "@/api/service-management/client";
import {FIRMWARE_KEY, isFirmwareChange} from "@/stores/autonomyPoliciesStore";

/** The envelope is edited in place; the parent owns the object. */
const envelope = defineModel<Envelope>({required: true});

const {t} = useI18n();
const prefix = 'drawer.section.services.autonomyPolicies';
const actionItems = computed(() => ['UPDATE', 'DEPLOY', 'UNDEPLOY', 'ROLLOUT', 'FIRMWARE_UPDATE']
    .map(value => ({value, title: t(`changes.action.${value}`)})));

// The parent completes the nested parts before editing (see completeEnvelope)
const rateLimit = computed<RateLimit>(() => envelope.value.rateLimit!);
const allowedChanges = computed<AllowedChange[]>(() => envelope.value.allowedChanges!);
const requiredEvidence = computed<RequiredEvidence[]>(() => envelope.value.requiredEvidence!);

const versionJumpItems = computed(() => (['PATCH', 'MINOR', 'MAJOR'] as const).map(value => ({
    value,
    title: t(`${prefix}.envelope.versionJump.${value}`),
})));

/** Firmware needs a limit of the version jump: suggest the smallest one. */
function addFirmwareLimit(actions: string[]) {
    if (actions.includes('FIRMWARE_UPDATE') && !allowedChanges.value.some(isFirmwareChange)) {
        allowedChanges.value.push({key: FIRMWARE_KEY, maxVersionJump: 'PATCH', allowedValues: []});
    }
}
</script>
