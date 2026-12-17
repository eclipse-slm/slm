import {useI18n} from "vue-i18n";
import {useToast} from "vue-toast-notification";
import ServiceManagementClient from "@/api/service-management/service-management-client";
import logRequestError from "@/api/restApiHelper";
import type {ServiceRollout} from "@/api/service-management/client";
import type {RowAction} from "@/components/tables/rowActions";

/** Pause / resume / cancel of a rollout as RowActions; onChanged gets the updated rollout. */
export function useServiceRolloutActions(onChanged: (rollout: ServiceRollout) => void) {
  const {t} = useI18n();
  const $toast = useToast();

  function run(call: Promise<{ data: ServiceRollout }>) {
    call.then(response => onChanged(response.data)).catch(e => {
      $toast.error(e?.response?.data?.message || t('ServiceRollouts.actionFailed'));
      logRequestError(e);
    });
  }

  /**
   * Pause / resume / cancel for creator and admins (canControl / canResume). Cancelling a rollout that waits for
   * approval withdraws its change request.
   */
  function actions(rollout: ServiceRollout): RowAction[] {
    const id = rollout.id!;
    const state = rollout.state;
    const canControl = rollout.canControl === true;
    return [
      {
        key: 'pause', title: t('ServiceRollouts.actions.pause'), icon: 'mdi-pause',
        hidden: !canControl || (state !== 'PENDING' && state !== 'RUNNING'),
        onClick: () => run(ServiceManagementClient.serviceRolloutsApi.pauseServiceRollout(id)),
      },
      {
        key: 'resume', title: t('ServiceRollouts.actions.resume'), icon: 'mdi-play',
        hidden: rollout.canResume !== true || state !== 'PAUSED',
        onClick: () => run(ServiceManagementClient.serviceRolloutsApi.resumeServiceRollout(id)),
      },
      {
        key: 'cancel', title: t('ServiceRollouts.actions.cancel'), icon: 'mdi-cancel', color: 'error',
        hidden: !canControl
          || (state !== 'PENDING_APPROVAL' && state !== 'PENDING' && state !== 'RUNNING' && state !== 'PAUSED'),
        onClick: () => run(ServiceManagementClient.serviceRolloutsApi.cancelServiceRollout(id)),
      },
    ];
  }

  return {actions};
}
