<template>
  <CustomDialog
    :show="show"
    width="700"
    :title="$t('admin.users.addTitle')"
    @canceled="emit('canceled')"
  >
    <template #content>
      <ValidationForm
        v-if="show"
        ref="validationForm"
      >
        <div class="user-form">
          <Field
            v-for="input in INPUTS"
            :key="input.key"
            v-slot="{ field, errors }"
            v-model="form[input.key]"
            :name="input.key"
            :rules="input.rule"
          >
            <v-text-field
              v-bind="field"
              :type="input.type"
              :label="$t(`admin.users.${input.key}`)"
              :error-messages="errors"
              :model-value="form[input.key]"
              :autocomplete="input.type === 'password' ? 'new-password' : 'off'"
            />
          </Field>
        </div>
        <v-checkbox
          v-model="form.isPasswordTemporary"
          :label="$t('admin.users.temporary')"
          hide-details
        />
        <h3>{{ $t('admin.users.roles') }}</h3>
        <UserRolesSelect
          v-model="form.roles"
          :roles="assignableRoles"
        />
        <v-alert
          v-if="error"
          type="error"
          class="mt-4"
        >
          {{ error }}
        </v-alert>
      </ValidationForm>
    </template>
    <template #actions>
      <v-spacer />
      <v-btn @click="emit('canceled')">
        {{ $t('admin.cancel') }}
      </v-btn>
      <v-btn
        color="primary"
        :loading="saving"
        @click="save"
      >
        {{ $t('admin.add') }}
      </v-btn>
    </template>
  </CustomDialog>
</template>

<script setup lang="ts">
import {ref, watch} from 'vue';
import {useI18n} from 'vue-i18n';
import {Field, Form as ValidationForm} from 'vee-validate';
import * as yup from 'yup';
import PlatformManagementClient from '@/api/platform-management/platform-management-client';
import UserRolesSelect from '@/components/admin/UserRolesSelect.vue';
import CustomDialog from '@/components/base/CustomDialog.vue';
import {apiErrorMessage} from '@/utils/apiError';
import {useToast} from '@/utils/toast';

const props = defineProps<{
  show: boolean;
  assignableRoles: string[];
}>();
const emit = defineEmits<{canceled: [], created: []}>();

const {t} = useI18n();
const $toast = useToast();

const required = () => yup.string().required(() => t('admin.users.required'));
const INPUTS = [
  {key: 'username', type: 'text', rule: required().matches(/^[A-Za-z][A-Za-z0-9_-]*$/, () => t('admin.users.usernameRule'))},
  {key: 'email', type: 'email', rule: required().email(() => t('admin.users.emailRule'))},
  {key: 'firstName', type: 'text', rule: required().matches(/^[A-Za-z][A-Za-z .-]*$/, () => t('admin.users.firstNameRule'))},
  {key: 'lastName', type: 'text', rule: required().matches(/^[A-Za-z][A-Za-z.-]*$/, () => t('admin.users.lastNameRule'))},
  {key: 'password', type: 'password', rule: required()},
] as const;

const emptyForm = () => ({
  username: '',
  firstName: '',
  lastName: '',
  email: '',
  password: '',
  isPasswordTemporary: false,
  roles: ['slm-operator'],
});

const form = ref(emptyForm());
const validationForm = ref<InstanceType<typeof ValidationForm>>();
const saving = ref(false);
const error = ref('');

watch(() => props.show, () => {
  form.value = emptyForm();
  error.value = '';
});

async function save() {
  if (!(await validationForm.value?.validate())?.valid) {
    return;
  }
  const {username, firstName, lastName, email} = form.value;
  const user = {
    ...form.value,
    username: username.trim(),
    firstName: firstName.trim(),
    lastName: lastName.trim(),
    email: email.trim(),
  };
  saving.value = true;
  error.value = '';
  try {
    await PlatformManagementClient.createUser(user);
    $toast.info(t('admin.users.created', {name: user.username}));
    emit('created');
  } catch (e) {
    error.value = apiErrorMessage(e, t('admin.users.createFailed'));
  } finally {
    saving.value = false;
  }
}
</script>

<style scoped>
.user-form {
  display: grid;
  gap: 4px 16px;
  grid-template-columns: repeat(auto-fit, minmax(min(260px, 100%), 1fr));
}

h3 { margin: 12px 0 4px; font-size: 15px; font-weight: 600; }
</style>
