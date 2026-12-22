import {ref} from "vue";
import {i18n} from "@/utils/i18n";
import {useToast} from "@/utils/toast";
import logRequestError from "@/api/restApiHelper";
import ServiceManagementClient from "@/api/service-management/service-management-client";
import type {ChangeRequest, DecisionRequest} from "@/api/service-management/client";

export type ChangeRequestCommand = 'submit' | 'approve' | 'reject' | 'withdraw' | 'execute' | 'review';

/** Message of a refused request: the server explains why (four eyes, already decided, ...). */
function errorMessage(e: unknown): string {
  const response = (e as { response?: { data?: { message?: string } | string, status?: number } })?.response;
  const data = response?.data;
  const message = typeof data === 'string' ? data : data?.message;
  return message || (response?.status
    ? i18n.t('changes.requestFailedStatus', {status: response.status})
    : i18n.t('changes.requestFailed'));
}

/** Runs the state changes of a change request with toasts; returns the updated request or null on failure. */
export function useChangeRequestCommands() {
  const $toast = useToast();
  const running = ref<ChangeRequestCommand | null>(null);

  async function run(command: ChangeRequestCommand, id: string, decision?: DecisionRequest): Promise<ChangeRequest | null> {
    const api = ServiceManagementClient.changeRequestsApi;
    running.value = command;
    try {
      let response;
      switch (command) {
        case 'submit': response = await api.submit(id); break;
        case 'approve': response = await api.approve(id, decision); break;
        case 'reject': response = await api.reject(id, decision); break;
        case 'withdraw': response = await api.withdraw(id); break;
        case 'execute': response = await api.execute(id); break;
        case 'review': response = await api.confirmReview(id, decision); break;
      }
      $toast.success(i18n.t(`changes.done.${command}`));
      return response.data;
    } catch (e) {
      logRequestError(e);
      $toast.error(errorMessage(e));
      return null;
    } finally {
      running.value = null;
    }
  }

  async function archive(ids: string[]): Promise<boolean> {
    try {
      await ServiceManagementClient.changeRequestsApi.archive(ids);
      $toast.success(i18n.t('changes.done.archive', {n: ids.length}, ids.length));
      return true;
    } catch (e) {
      logRequestError(e);
      $toast.error(errorMessage(e));
      return false;
    }
  }

  return {run, archive, running, errorMessage};
}
