import {reactive, ref} from "vue";
import {useI18n} from "vue-i18n";
import {useToast} from "@/utils/toast";
import logRequestError from "@/api/restApiHelper";
import ServiceManagementClient from "@/api/service-management/service-management-client";
import type {ChangeRequestCreateRequest} from "@/api/service-management/client";
import type {RowAction} from "@/components/tables/rowActions";
import {type ServiceRow, type VersionChange, versionChanges} from "@/components/services/serviceInstances";
import {useGatedJobsStore} from "@/stores/gatedJobsStore";
import {useServiceInstancesStore} from "@/stores/serviceInstancesStore";
import {useServiceOfferingsStore} from "@/stores/serviceOfferingsStore";
import {errorMessage, isChangeRequestRequired} from "@/utils/changeRequests";
import {isWaitingForProductionWindow} from "@/utils/gatedJob";
import {removalDependencyWarnings, versionChangeDependencyWarnings} from "@/utils/offeringDependencies";

/**
 * Change of the version and deletion of a service as RowActions. Both ask first: the page shows ServiceActionDialogs
 * with the returned dialogs.
 */
export function useServiceActions() {
  const {t} = useI18n();
  const $toast = useToast();
  const instancesStore = useServiceInstancesStore();
  const offeringsStore = useServiceOfferingsStore();
  const gatedJobsStore = useGatedJobsStore();
  const api = ServiceManagementClient.serviceInstancesApi;

  const serviceToDelete = ref<ServiceRow | null>(null);
  const deleteWarnings = ref<string[]>([]);
  const versionChange = ref<{ row: ServiceRow, target: VersionChange } | null>(null);
  const versionWarnings = ref<string[]>([]);
  /** Set when change control rejects an update or undeploy: offers to submit it as a change request. */
  const proposal = ref<{ draft: ChangeRequestCreateRequest, reason: string | null } | null>(null);

  const rowName = (row: ServiceRow) => t('services.nameOnTarget', {name: row.name, target: row.target});

  function actions(row: ServiceRow): RowAction[] {
    const changes = versionChanges(offeringsStore.serviceOfferingById(row.instance.serviceOfferingId),
      row.instance.serviceOfferingVersionId);
    return [
      {
        key: 'change-version', title: t('services.changeVersion.action'), icon: 'mdi-upload', disabled: changes.length === 0,
        children: [
          {key: 'versions', header: true, title: t('services.changeVersion.available')},
          ...changes.map(change => ({
            key: change.versionId,
            title: change.version,
            icon: change.newer ? 'mdi-upload' : 'mdi-download',
            color: change.newer ? 'success' : 'warning',
            onClick: () => onVersionChange(row, change),
          })),
        ],
      },
      {key: 'delete', title: t('services.delete.confirm'), icon: 'mdi-delete-outline', color: 'error',
        disabled: row.instance.markedForDelete, onClick: () => onDelete(row)},
    ];
  }

  function onDelete(row: ServiceRow) {
    serviceToDelete.value = row;
    deleteWarnings.value = [];
    removalDependencyWarnings(api, row.instance.id!).then(warnings => {
      if (serviceToDelete.value?.instance.id === row.instance.id) {
        deleteWarnings.value = warnings;
      }
    });
  }

  function onVersionChange(row: ServiceRow, target: VersionChange) {
    versionChange.value = {row, target};
    versionWarnings.value = [];
    versionChangeDependencyWarnings(api, row.instance.id!, target.versionId).then(warnings => {
      if (versionChange.value?.target.versionId === target.versionId && versionChange.value.row.instance.id === row.instance.id) {
        versionWarnings.value = warnings;
      }
    });
  }

  /** True if the job waits for the production window: the instance stays as it is until the window opens. */
  function noticeWaiting(response: { status?: number }): boolean {
    if (!isWaitingForProductionWindow(response)) {
      return false;
    }
    $toast.info(t('ProductionWindows.Notice.Waiting'));
    gatedJobsStore.getWaitingJobs();
    return true;
  }

  function onRejected(error: unknown, draft: ChangeRequestCreateRequest, message: string) {
    if (isChangeRequestRequired(error)) {
      proposal.value = {draft, reason: errorMessage(error)};
    } else {
      logRequestError(error);
      $toast.error(errorMessage(error) ?? message);
    }
  }

  function onDeleteConfirmed() {
    const row = serviceToDelete.value!;
    serviceToDelete.value = null;
    api.deleteServiceInstance(row.instance.id!).then(response => {
      if (!noticeWaiting(response)) {
        instancesStore.setServiceMarkedForDelete(row.instance);
        instancesStore.updateStore();
        $toast.info(t('services.delete.started'));
      }
    }).catch(error => onRejected(error, {
      action: 'UNDEPLOY',
      title: t('services.delete.proposal', {name: rowName(row)}),
      targetServiceInstanceId: row.instance.id,
    }, t('services.delete.failed')));
  }

  function onVersionChangeConfirmed() {
    const {row, target} = versionChange.value!;
    versionChange.value = null;
    api.updateServiceInstanceToVersion(row.instance.id!, target.versionId).then(response => {
      if (!noticeWaiting(response)) {
        $toast.info(t('services.changeVersion.started'));
      }
    }).catch(error => onRejected(error, {
      action: 'UPDATE',
      title: t('services.changeVersion.proposal', {name: rowName(row), version: target.version}),
      targetServiceInstanceId: row.instance.id,
      toVersionId: target.versionId,
    }, t('services.changeVersion.failed')));
  }

  const dialogs = reactive({
    serviceToDelete, deleteWarnings, versionChange, versionWarnings, proposal, rowName, onDeleteConfirmed, onVersionChangeConfirmed,
    cancelDelete: () => { serviceToDelete.value = null; },
    cancelVersionChange: () => { versionChange.value = null; },
    closeProposal: () => { proposal.value = null; },
  });

  return {actions, dialogs};
}
