import {defineStore} from "pinia";
import ResourceManagementClient from "@/api/resource-management/resource-management-client";
import type {GatedResourceJob} from "@/api/resource-management/client";
import i18n from '@/utils/i18n';
import {isWaitingForProductionWindow, type JobResponse} from "@/utils/gatedJob";
import {AWAITING_APPROVAL, isAwaitingApproval} from "@/utils/resourceJobProposal";
import {useToast} from "@/utils/toast";

/** Job whose change request the user is asked for. */
export interface ResourceJobProposal {
    job: GatedResourceJob,
    justRequested: boolean,
}

interface GatedResourceJobsStoreState {
    /** Capability, cluster and firmware jobs that wait for an approval or for production windows, newest first. */
    waitingJobs: GatedResourceJob[],
    proposal: ResourceJobProposal | null,
}

const POLL_INTERVAL_MS = 30000;
let pollTimer: ReturnType<typeof setInterval> | null = null;

export const useGatedResourceJobsStore = defineStore('gatedResourceJobsStore', {
    state: (): GatedResourceJobsStoreState => ({
        waitingJobs: [],
        proposal: null,
    }),

    actions: {
        async getWaitingJobs() {
            try {
                const api = ResourceManagementClient.gatedResourceJobsApi;
                const [awaitingApproval, waiting] = await Promise.all([
                    api.getGatedResourceJobs(AWAITING_APPROVAL as 'WAITING'),
                    api.getGatedResourceJobs('WAITING'),
                ]);
                this.waitingJobs = [...(awaitingApproval.data ?? []), ...(waiting.data ?? [])];
            } catch (e) {
                // Not fatal for the page that shows them
                console.error('Failed to get the waiting gated resource jobs', e);
            }
        },

        async cancel(gatedJobId: string) {
            await ResourceManagementClient.gatedResourceJobsApi.cancelGatedResourceJob(gatedJobId);
            this.waitingJobs = this.waitingJobs.filter(job => job.id !== gatedJobId);
            await this.getWaitingJobs();
        },

        propose(job: GatedResourceJob, justRequested = false) {
            this.proposal = {job, justRequested};
        },

        closeProposal() {
            this.proposal = null;
        },

        /**
         * Tells the user if the requested job waits (202) instead of having been started. A job on a resource under
         * change control needs a change request: the user is asked for it.
         */
        noticeIfWaiting(response?: JobResponse & {data?: unknown} | null): boolean {
            if (!isWaitingForProductionWindow(response)) {
                return false;
            }
            const job = response?.data as GatedResourceJob | undefined;
            if (job && isAwaitingApproval(job)) {
                this.propose(job, true);
                void this.getWaitingJobs();
                return true;
            }
            useToast().info(i18n.global.t('ProductionWindows.Notice.Waiting'));
            void this.getWaitingJobs();
            return true;
        },

        startPolling() {
            void this.getWaitingJobs();
            if (pollTimer === null) {
                pollTimer = setInterval(() => {
                    void this.getWaitingJobs();
                }, POLL_INTERVAL_MS);
            }
        },

        stopPolling() {
            if (pollTimer !== null) {
                clearInterval(pollTimer);
                pollTimer = null;
            }
        },
    },
});
