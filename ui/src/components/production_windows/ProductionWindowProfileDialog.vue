<script setup lang="ts">
import { computed, ref, watch } from 'vue';
import { useI18n } from 'vue-i18n';
import { useToast } from '@/utils/toast';
import logRequestError from '@/api/restApiHelper';
import type { ProductionWindowProfile } from '@/api/resource-management/client';
import ConfirmDialog from '@/components/base/ConfirmDialog.vue';
import {
  buildProfileRequest,
  CONDITION_OPERATORS,
  isProfileNameTaken,
  newConditionFormData,
  newProfileFormData,
  profileToFormData,
  validateProfileForm,
} from '@/components/production_windows/productionWindowForm';
import type { ProfileFormData } from '@/components/production_windows/productionWindowForm';
import { useProductionWindowsStore } from '@/stores/productionWindowsStore';

const props = defineProps<{ show: boolean; profile: ProductionWindowProfile | null }>();
const emit = defineEmits(['canceled', 'confirmed']);

const { t } = useI18n();
const $toast = useToast();
const store = useProductionWindowsStore();
const prefix = 'ProductionWindows';

const isEdit = computed(() => props.profile !== null);
const loading = ref(false);
const saveAttempted = ref(false);
const initialForm = ref('');
const form = ref<ProfileFormData>(newProfileFormData());
// Show problems only once the user changed something or tried to save
const touched = computed(() => saveAttempted.value || JSON.stringify(form.value) !== initialForm.value);

const operatorItems = computed(() => CONDITION_OPERATORS.map(operator => ({
  value: operator,
  title: t(`${prefix}.Operators.${operator}`),
})));

watch(() => props.show, (show) => {
  if (show) {
    form.value = props.profile ? profileToFormData(props.profile) : newProfileFormData();
    initialForm.value = JSON.stringify(form.value);
    saveAttempted.value = false;
  }
}, { immediate: true });

const nameTaken = computed(() => isProfileNameTaken(form.value.name, store.profiles, props.profile?.id));
const errors = computed(() => validateProfileForm(form.value)
  .map(error => t(`${prefix}.Validation.${error.key}`, error.params ?? {})));
const isValid = computed(() => errors.value.length === 0 && !nameTaken.value);

function addCondition() {
  form.value.conditions.push(newConditionFormData());
}

function removeCondition(index: number) {
  form.value.conditions.splice(index, 1);
}

async function save() {
  saveAttempted.value = true;
  if (!isValid.value) {
    return;
  }
  loading.value = true;
  const body = buildProfileRequest(form.value);
  try {
    const profileId = props.profile?.id;
    if (profileId) {
      await store.updateProfile(profileId, body);
      $toast.info(t(`${prefix}.Profiles.Updated`));
    } else {
      await store.createProfile(body);
      $toast.info(t(`${prefix}.Profiles.Created`));
    }
    emit('confirmed');
  } catch (e) {
    logRequestError(e);
    const detail = (e as { response?: { data?: { message?: string } } })?.response?.data?.message;
    const text = t(isEdit.value ? `${prefix}.Profiles.UpdateFailed` : `${prefix}.Profiles.CreateFailed`);
    $toast.error(detail ? `${text}: ${detail}` : text);
  } finally {
    loading.value = false;
  }
}
</script>

<template>
  <ConfirmDialog
    :show="show"
    :title="t(isEdit ? `${prefix}.Profiles.EditTitle` : `${prefix}.Profiles.AddTitle`)"
    width="900px"
    :cancel-button-label="t(`${prefix}.Form.Cancel`)"
    :confirm-button-label="t(isEdit ? `${prefix}.Form.Save` : `${prefix}.Form.Create`)"
    :confirm-button-disabled="!isValid"
    :confirm-loading="loading"
    @canceled="emit('canceled')"
    @confirmed="save"
  >
    <template #content>
      <form @submit.prevent>
        <v-text-field
          v-model="form.name"
          :label="t(`${prefix}.Form.Name`)"
          required
          :error-messages="nameTaken ? [t(`${prefix}.Form.NameTaken`)] : []"
        />
        <v-textarea
          v-model="form.description"
          :label="t(`${prefix}.Form.Description`)"
          rows="2"
          auto-grow
        />

        <div class="text-title-small mt-2 mb-2">
          {{ t(`${prefix}.Form.Calendar`) }}
        </div>
        <v-text-field
          v-model="form.calendarSemanticId"
          :label="t(`${prefix}.Form.CalendarSemanticId`)"
          :hint="t(`${prefix}.Form.CalendarSemanticIdHint`)"
          persistent-hint
        />
        <v-combobox
          v-model="form.windowVariables"
          class="mt-2"
          :label="t(`${prefix}.Form.WindowVariables`)"
          :hint="t(`${prefix}.Form.WindowVariablesHint`)"
          persistent-hint
          multiple
          chips
          closable-chips
        />
        <v-checkbox
          v-model="form.nonProductionTime"
          :label="t(`${prefix}.Form.NonProductionTime`)"
          hide-details
        />
        <v-row class="mt-2">
          <v-col
            cols="12"
            md="6"
          >
            <v-text-field
              v-model="form.minRemainingWindowMinutes"
              type="number"
              min="0"
              :label="t(`${prefix}.Form.MinRemainingWindowMinutes`)"
              :hint="t(`${prefix}.Form.MinRemainingWindowMinutesHint`)"
              persistent-hint
            />
          </v-col>
          <v-col
            cols="12"
            md="6"
          >
            <v-text-field
              v-model="form.maxCalendarAgeMinutes"
              type="number"
              min="1"
              clearable
              :label="t(`${prefix}.Form.MaxCalendarAgeMinutes`)"
              :hint="t(`${prefix}.Form.MaxCalendarAgeMinutesHint`)"
              persistent-hint
            />
          </v-col>
        </v-row>

        <div class="text-title-small mt-4 mb-2">
          {{ t(`${prefix}.Form.Timing`) }}
        </div>
        <v-row>
          <v-col
            cols="12"
            md="6"
          >
            <v-text-field
              v-model="form.timeoutMinutes"
              type="number"
              min="1"
              :label="t(`${prefix}.Form.TimeoutMinutes`)"
              :hint="t(`${prefix}.Form.TimeoutMinutesHint`)"
              persistent-hint
            />
          </v-col>
          <v-col
            cols="12"
            md="6"
          >
            <v-text-field
              v-model="form.pollIntervalSeconds"
              type="number"
              min="10"
              :label="t(`${prefix}.Form.PollIntervalSeconds`)"
              :hint="t(`${prefix}.Form.PollIntervalSecondsHint`)"
              persistent-hint
            />
          </v-col>
        </v-row>

        <div class="d-flex align-center mt-4">
          <div>
            <div class="text-title-small">
              {{ t(`${prefix}.Form.Conditions`) }}
            </div>
            <div class="text-body-small text-medium-emphasis">
              {{ t(`${prefix}.Form.ConditionsHint`) }}
            </div>
          </div>
          <v-spacer />
          <v-btn
            variant="text"
            color="primary"
            prepend-icon="mdi-plus"
            @click="addCondition"
          >
            {{ t(`${prefix}.Form.AddCondition`) }}
          </v-btn>
        </div>
        <div
          v-if="form.conditions.length === 0"
          class="text-body-medium text-medium-emphasis my-2"
        >
          {{ t(`${prefix}.Form.NoConditions`) }}
        </div>
        <v-card
          v-for="(condition, index) in form.conditions"
          :key="index"
          variant="outlined"
          class="my-2 pa-3"
        >
          <div class="d-flex align-center mb-2">
            <span class="text-label-large">{{ t(`${prefix}.Form.Condition`, { number: index + 1 }) }}</span>
            <v-spacer />
            <v-btn
              icon="mdi-delete"
              variant="text"
              size="small"
              color="error"
              :title="t(`${prefix}.Form.RemoveCondition`)"
              @click="removeCondition(index)"
            />
          </div>
          <v-text-field
            v-model="condition.submodelSemanticId"
            :label="t(`${prefix}.Form.SubmodelSemanticId`)"
            density="compact"
          />
          <v-row>
            <v-col
              cols="12"
              md="8"
            >
              <v-text-field
                v-model="condition.idShortPath"
                :label="t(`${prefix}.Form.IdShortPath`)"
                density="compact"
              />
            </v-col>
            <v-col
              cols="12"
              md="4"
            >
              <v-select
                v-model="condition.operator"
                :items="operatorItems"
                :label="t(`${prefix}.Form.Operator`)"
                density="compact"
              />
            </v-col>
          </v-row>
          <v-combobox
            v-model="condition.values"
            :label="t(`${prefix}.Form.Values`)"
            :hint="t(`${prefix}.Form.ValuesHint`)"
            density="compact"
            multiple
            chips
            closable-chips
          />
          <v-row class="mt-1">
            <v-col
              cols="12"
              md="8"
            >
              <v-text-field
                v-model="condition.timestampPath"
                :label="t(`${prefix}.Form.TimestampPath`)"
                :hint="t(`${prefix}.Form.TimestampPathHint`)"
                density="compact"
              />
            </v-col>
            <v-col
              cols="12"
              md="4"
            >
              <v-text-field
                v-model="condition.maxAgeSeconds"
                type="number"
                min="1"
                clearable
                :label="t(`${prefix}.Form.MaxAgeSeconds`)"
                density="compact"
              />
            </v-col>
          </v-row>
          <v-text-field
            v-model="condition.description"
            :label="t(`${prefix}.Form.ConditionDescription`)"
            density="compact"
            hide-details
          />
        </v-card>

        <v-alert
          v-if="touched && errors.length > 0"
          type="warning"
          variant="tonal"
          density="compact"
          class="mt-4"
        >
          <div
            v-for="error in errors"
            :key="error"
          >
            {{ error }}
          </div>
        </v-alert>
      </form>
    </template>
  </ConfirmDialog>
</template>
