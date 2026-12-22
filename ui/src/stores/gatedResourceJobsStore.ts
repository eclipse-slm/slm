import {defineStore} from "pinia";
import ResourceManagementClient from "@/api/resource-management/resource-management-client";
import type {GatedResourceJob} from "@/api/resource-management/client";
import i18n from '@/utils/i18n';
import {isWaitingForProductionWindow, type JobResponse} from "@/utils/gatedJob";
import {useToast} from "@/utils/toast";

interface GatedResourceJobsStoreState {
    /** Capability, cluster and firmware jobs that wait for the production windows of their resources, newest first. */
    waitingJobs: GatedResourceJob[],
}

const POLL_INTERVAL_MS = 30000;
let pollTimer: ReturnType<typeof setInterval> | null = null;

export const useGatedResourceJobsStore = defineStore('gatedResourceJobsStore', {
    state: (): GatedResourceJobsStoreState => ({
        waitingJobs: [],
    }),

    actions: {
        async getWaitingJobs() {
            try {
                const response = await ResourceManagementClient.gatedResourceJobsApi.getGatedResourceJobs('WAITING');
                this.waitingJobs = response.data ?? [];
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

        /** Tells the user if the requested job waits (202) instead of having been started. */
        noticeIfWaiting(response?: JobResponse | null): boolean {
            if (!isWaitingForProductionWindow(response)) {
                return false;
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
