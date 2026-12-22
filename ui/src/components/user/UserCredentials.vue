<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import PlatformManagementClient from '@/api/platform-management/platform-management-client'
import type { CredentialEntityLinkReadDTO, CredentialReadDTO } from '@/api/platform-management/client'
import CredentialDisplay from '@/components/credentials/CredentialDisplay.vue'
import { apiErrorMessage } from '@/utils/apiError'
import { stackedCells } from '@/utils/stackedCells'
import { useToast } from '@/utils/toast'
import ConfirmDialog from '@/components/base/ConfirmDialog.vue'
import RowWithLabel from '@/components/base/RowWithLabel.vue'
import CredentialCreateDialog from '@/components/credentials/CredentialCreateDialog.vue'
import { useUserStore } from '@/stores/userStore'

const credentials = ref<CredentialReadDTO[]>([])
const loading = ref(false)
const error = ref<string | null>(null)
const selectedScope = ref<string | null>(null)
const deletingId = ref<string | null>(null)
const showConfirmDeleteDialog = ref(false)
const credentialToDelete = ref<CredentialReadDTO | null>(null)
const searchQuery = ref<string | null>('')
const showCreateDialog = ref(false)

const { t, te } = useI18n()
const tableHeaders = computed(() => [
  { title: t('profile.credentials.name'), key: 'name' },
  { title: t('profile.credentials.type'), key: 'data.credentialDataType' },
  { title: t('profile.credentials.scopes'), key: 'scopes', sortable: false },
  { title: '', key: 'data-table-expand', sortable: false, align: 'end' as const },
])

const $toast = useToast()
const userStore = useUserStore()

onMounted(() => {
  loadUserCredentials()
})

function loadUserCredentials() {
  loading.value = true
  error.value = null
  PlatformManagementClient.credentialsApi.getCredentialsOfUser()
    .then((response) => {
      credentials.value = response.data ?? []
    })
    .catch((err) => {
      error.value = apiErrorMessage(err, t('profile.credentials.loadFailed'))
    })
    .finally(() => {
      loading.value = false
    })
}

const scopeOptions = computed(() => {
  const scopes = credentials.value.flatMap((c) => c.scopesRaw ?? [])
  return Array.from(new Set(scopes))
})

const filteredCredentials = computed(() => {
  const query = (searchQuery.value ?? '').trim().toLowerCase()
  const byScope = !selectedScope.value
    ? credentials.value
    : credentials.value.filter((c) => c.scopesRaw?.includes(selectedScope.value as string))

  if (!query) return byScope
  return byScope.filter((c) => {
    const scopes = (c.scopesRaw ?? []).join(' ').toLowerCase()
    const type = c.data?.credentialDataType?.toString().toLowerCase() ?? ''
    const username = (c.data && 'username' in c.data ? c.data.username : undefined)?.toString().toLowerCase() ?? ''
    const id = c.id?.toString().toLowerCase() ?? ''
    const name = c.name?.toString().toLowerCase() ?? ''
    return [scopes, type, username, id, name].some((value) => value.includes(query))
  })
})

const createScopes = computed(() => (selectedScope.value ? [selectedScope.value] : []))
const createEntityLinks = computed(() => (userStore.fullPathUserGroupId
  ? [{ entityType: 'USER_GROUP', entityId: userStore.fullPathUserGroupId }]
  : []
))

function getEntityLinks(credential: CredentialReadDTO): CredentialEntityLinkReadDTO[] {
  return credential.entityLinks ?? []
}

function isDeleteDisabled(credential: CredentialReadDTO) {
  const links = getEntityLinks(credential)
  return links.length === 0 || links.some((link) => link.entityType !== 'USER_GROUP')
}

function typeText(type?: string): string {
  const key = `profile.credentials.types.${type}`
  return te(key) ? t(key) : type ?? '–'
}

function requestDeleteCredential(credential: CredentialReadDTO) {
  credentialToDelete.value = credential
  showConfirmDeleteDialog.value = true
}

async function confirmDeleteCredential() {
  if (!credentialToDelete.value) return
  const credentialId = credentialToDelete.value.id
  deletingId.value = credentialId
  try {
    await PlatformManagementClient.credentialsApi.deleteCredential(credentialId)
    await loadUserCredentials()
    $toast.success(t('profile.credentials.deleted'))
  } catch (err) {
    console.error('Error deleting credential', err)
    $toast.error(apiErrorMessage(err, t('profile.credentials.deleteFailed')))
  } finally {
    deletingId.value = null
    showConfirmDeleteDialog.value = false
    credentialToDelete.value = null
  }
}

const confirmDeleteLoading = computed(() => deletingId.value !== null)
</script>

<template>
  <base-material-card :title="$t('profile.credentials.title')">
    <template #after-heading>
      <v-btn
        prepend-icon="mdi-plus"
        @click="showCreateDialog = true"
      >
        {{ $t('profile.credentials.add') }}
      </v-btn>
    </template>

    <v-alert
      v-if="error"
      type="error"
    >
      {{ error }}
    </v-alert>

    <v-progress-linear
      v-else-if="loading"
      indeterminate
      color="secondary"
    />

    <p
      v-else-if="credentials.length === 0"
      class="text-muted"
    >
      {{ $t('profile.credentials.emptyText') }}
    </p>

    <template v-else>
      <div class="credential-filter">
        <v-text-field
          v-model="searchQuery"
          :label="$t('profile.credentials.search')"
          prepend-inner-icon="mdi-magnify"
          density="compact"
          clearable
          hide-details
        />
        <v-select
          v-model="selectedScope"
          :items="scopeOptions"
          :label="$t('profile.credentials.scope')"
          density="compact"
          clearable
          hide-details
        />
      </div>

      <v-data-table
        class="slm-stack credential-table"
        :items="filteredCredentials"
        :headers="tableHeaders"
        :cell-props="stackedCells"
        :no-data-text="$t('profile.credentials.noMatch')"
        :hide-default-footer="filteredCredentials.length <= 10"
        item-value="id"
        show-expand
      >
        <template #item.scopes="{ item }">
          <v-chip
            v-for="scope in item.scopesRaw ?? []"
            :key="scope"
            size="small"
            class="mr-1"
          >
            {{ scope }}
          </v-chip>
        </template>
        <template #item.data.credentialDataType="{ item }">
          {{ typeText(item.data?.credentialDataType) }}
        </template>

        <template #expanded-row="{ columns, item }">
          <tr>
            <td :colspan="columns.length">
              <div class="py-4">
                <credential-display
                  :credential="item"
                  hide-name
                />
                <RowWithLabel
                  :label="$t('profile.credentials.id')"
                  :text="item.id"
                  :divider="false"
                />
                <RowWithLabel
                  :label="$t('profile.credentials.links')"
                  :divider="false"
                >
                  <template #content>
                    <span
                      v-if="getEntityLinks(item).length === 0"
                      class="text-muted"
                    >{{ $t('profile.credentials.noLinks') }}</span>
                    <div
                      v-for="link in getEntityLinks(item)"
                      :key="`${link.entityType}-${link.entityId}`"
                      class="credential-link"
                    >
                      {{ link.entityType }}: <span class="mono">{{ link.entityId }}</span>
                    </div>
                  </template>
                </RowWithLabel>
                <v-btn
                  class="mt-2"
                  color="error"
                  variant="tonal"
                  prepend-icon="mdi-delete-outline"
                  :loading="deletingId === item.id"
                  :disabled="isDeleteDisabled(item) || deletingId !== null"
                  @click="requestDeleteCredential(item)"
                >
                  {{ $t('profile.credentials.delete') }}
                </v-btn>
                <p
                  v-if="isDeleteDisabled(item)"
                  class="text-muted mt-2 mb-0"
                >
                  {{ $t('profile.credentials.deleteLocked') }}
                </p>
              </div>
            </td>
          </tr>
        </template>
      </v-data-table>
    </template>
  </base-material-card>

  <CredentialCreateDialog
    :show="showCreateDialog"
    :scopes="createScopes"
    :entity-links="createEntityLinks"
    @created="showCreateDialog = false; loadUserCredentials()"
    @canceled="showCreateDialog = false"
  />

  <ConfirmDialog
    :show="showConfirmDeleteDialog"
    :title="$t('profile.credentials.deleteTitle')"
    :text="$t('profile.credentials.deleteText', {name: credentialToDelete?.name || credentialToDelete?.id || ''})"
    :confirm-button-label="$t('profile.credentials.delete')"
    :cancel-button-label="$t('profile.credentials.cancel')"
    :attention="true"
    :confirm-loading="confirmDeleteLoading"
    @canceled="showConfirmDeleteDialog = false"
    @confirmed="confirmDeleteCredential"
  />
</template>

<style scoped>
.credential-filter {
  display: grid;
  gap: 12px;
  margin-bottom: 12px;
  grid-template-columns: repeat(auto-fit, minmax(min(200px, 100%), 1fr));
}

.credential-table { width: calc(100% + 36px); max-width: none; margin: 0 -18px -14px; }
.credential-link { overflow-wrap: anywhere; }
</style>
