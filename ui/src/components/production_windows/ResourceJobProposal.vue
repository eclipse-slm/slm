<template>
  <ChangeRequestProposalDialog
    :show="proposal !== null"
    :draft="draft"
    :reason="t('ProductionWindows.Approval.Reason')"
    @canceled="onCanceled"
    @submitted="store.closeProposal()"
  />
</template>

<script setup lang="ts">
import {computed} from 'vue';
import {useI18n} from 'vue-i18n';
import {useToast} from '@/utils/toast';
import logRequestError from '@/api/restApiHelper';
import ChangeRequestProposalDialog from '@/components/change_requests/ChangeRequestProposalDialog.vue';
import {changeRequestDraftOf} from '@/utils/resourceJobProposal';
import {useGatedResourceJobsStore} from '@/stores/gatedResourceJobsStore';

/*
 * Asks for the change request of a job on a resource under change control, wherever the job was requested. Closing the
 * dialog of a job that was just requested drops the job: without a change request it would never start.
 */
const {t} = useI18n();
const $toast = useToast();
const store = useGatedResourceJobsStore();

const proposal = computed(() => store.proposal);
const draft = computed(() => proposal.value
  ? changeRequestDraftOf(proposal.value.job, t(`ProductionWindows.JobTypes.${proposal.value.job.kind}`))
  : null);

async function onCanceled() {
  const closed = proposal.value;
  store.closeProposal();
  if (!closed?.justRequested || !closed.job.id) {
    return;
  }
  try {
    await store.cancel(closed.job.id);
    $toast.info(t('ProductionWindows.Approval.NotRequested'));
  } catch (e) {
    logRequestError(e);
    $toast.error(t('ProductionWindows.Jobs.CancelFailed'));
  }
}
</script>
