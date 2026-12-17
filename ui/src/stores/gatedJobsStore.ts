import {defineStore} from "pinia";
import ServiceManagementClient from "@/api/service-management/service-management-client";
import type {GatedServiceJob} from "@/api/service-management/client";

interface GatedJobsStoreState {
    /** Jobs of the user that wait for the production window of their resource, newest first. */
    waitingJobs: GatedServiceJob[],
}

const POLL_INTERVAL_MS = 30000;
let pollTimer: ReturnType<typeof setInterval> | null = null;

export const useGatedJobsStore = defineStore('gatedJobsStore', {
    state: (): GatedJobsStoreState => ({
        waitingJobs: [],
    }),

    getters: {
        waitingJobOfServiceInstance: (state) => (serviceInstanceId?: string | null) =>
            serviceInstanceId ? state.waitingJobs.find(job => job.serviceInstanceId === serviceInstanceId) : undefined,
    },

    actions: {
        async getWaitingJobs() {
            try {
                const response = await ServiceManagementClient.gatedServiceJobsApi.getGatedJobs('WAITING');
                this.waitingJobs = response.data ?? [];
            } catch (e) {
                // Not fatal for the page that shows them (e.g. a backend without production windows).
                console.error('Failed to get the waiting gated service jobs', e);
            }
        },

        async cancel(gatedJobId: string) {
            await ServiceManagementClient.gatedServiceJobsApi.cancelGatedJob(gatedJobId);
            this.waitingJobs = this.waitingJobs.filter(job => job.id !== gatedJobId);
            await this.getWaitingJobs();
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
