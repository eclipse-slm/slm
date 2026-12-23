import {defineStore} from "pinia";
import AnsibleServiceClient from "@/api/ansible-service/ansible-service-client";
import type {AnsibleJobDTO} from "@/api/ansible-service/client";
import logRequestError from "@/api/restApiHelper";
import ApiState from "@/api/apiState";
import {isFinalJobStatus} from "@/utils/jobStatus";

const POLL_INTERVAL_MS = 5000;

export interface JobsStoreState {
    apiState: number,
    jobs: AnsibleJobDTO[],
}

let pollTimer: ReturnType<typeof setInterval> | null = null;

export const useJobsStore = defineStore('jobsStore', {
    state: (): JobsStoreState => ({
        apiState: ApiState.INIT,
        jobs: [],
    }),

    getters: {
        activeJobs: (state) => state.jobs.filter(job => !isFinalJobStatus(job.status)),
    },

    actions: {
        async getJobs() {
            try {
                const result = await AnsibleServiceClient.jobsApi.getJobs();
                this.jobs = [...(result.data ?? [])].sort(
                    (a, b) => new Date(b.createdAt ?? 0).getTime() - new Date(a.createdAt ?? 0).getTime());
            } catch (e) {
                logRequestError(e);
                throw e;
            }
            this.updatePolling();
        },

        /** Polls while at least one job is not finished; stops otherwise. */
        updatePolling() {
            const needed = this.jobs.some(job => !isFinalJobStatus(job.status));
            if (needed && pollTimer === null) {
                pollTimer = setInterval(() => {
                    this.getJobs().catch(() => undefined);
                }, POLL_INTERVAL_MS);
            } else if (!needed && pollTimer !== null) {
                clearInterval(pollTimer);
                pollTimer = null;
            }
        },

        async cancelJob(jobId: string) {
            await AnsibleServiceClient.jobsApi.cancelJob(jobId);
            await this.getJobs();
        },

        async updateStore() {
            if (this.apiState === ApiState.INIT) {
                this.apiState = ApiState.LOADING;
            } else {
                this.apiState = ApiState.UPDATING;
            }

            return this.getJobs().then(() => {
                this.apiState = ApiState.LOADED;
            }).catch((e) => {
                this.apiState = ApiState.ERROR;
                console.log("Failed to update jobsStore: ", e);
            });
        },
    }
});
