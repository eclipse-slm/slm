<template>
  <ServiceInstanceDeleteDialog
    :service="dialogs.serviceToDelete?.instance"
    :name="dialogs.serviceToDelete ? dialogs.rowName(dialogs.serviceToDelete) : ''"
    :show="dialogs.serviceToDelete !== null"
    :dependency-warnings="dialogs.deleteWarnings"
    @canceled="dialogs.cancelDelete"
    @confirmed="dialogs.onDeleteConfirmed"
  />

  <ConfirmDialog
    :show="dialogs.versionChange !== null"
    :title="$t('services.changeVersion.title')"
    :confirm-button-label="$t('services.changeVersion.confirm')"
    :cancel-button-label="$t('services.cancel')"
    width="480"
    @canceled="dialogs.cancelVersionChange"
    @confirmed="dialogs.onVersionChangeConfirmed"
  >
    <template #content>
      <p v-if="dialogs.versionChange">
        {{ $t('services.changeVersion.text', {
          name: dialogs.rowName(dialogs.versionChange.row),
          from: dialogs.versionChange.row.version,
          to: dialogs.versionChange.target.version,
        }) }}
      </p>
      <DependencyWarnings :warnings="dialogs.versionWarnings" />
    </template>
  </ConfirmDialog>

  <ChangeRequestProposalDialog
    :show="dialogs.proposal !== null"
    :draft="dialogs.proposal?.draft"
    :reason="dialogs.proposal?.reason"
    @canceled="dialogs.closeProposal"
    @submitted="dialogs.closeProposal"
  />
</template>

<script setup lang="ts">
/** Dialogs of useServiceActions. */
import ConfirmDialog from "@/components/base/ConfirmDialog.vue";
import ChangeRequestProposalDialog from "@/components/change_requests/ChangeRequestProposalDialog.vue";
import DependencyWarnings from "@/components/services/DependencyWarnings.vue";
import ServiceInstanceDeleteDialog from "@/components/services/ServiceInstanceDeleteDialog.vue";
import type {useServiceActions} from "@/components/services/useServiceActions";

defineProps<{ dialogs: ReturnType<typeof useServiceActions>['dialogs'] }>();
</script>
