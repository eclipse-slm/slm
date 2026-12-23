import {defineStore} from "pinia";
import type {AxiosError} from "axios";
import AnsibleServiceClient from "@/api/ansible-service/ansible-service-client";
import type {
    AnsibleImageDTO,
    AnsibleJobDTO,
    AnsibleJobStatus,
    AnsibleServiceStatusDTO,
} from "@/api/ansible-service/client";
import logRequestError from "@/api/restApiHelper";
import ApiState from "@/api/apiState";

const POLL_INTERVAL_MS = 5000;
const PULL_POLL_INTERVAL_MS = 3000;

export type SinceRange = '1h' | '24h' | '7d' | '30d' | 'all';

const SINCE_MS: Record<Exclude<SinceRange, 'all'>, number> = {
    '1h': 3600_000,
    '24h': 24 * 3600_000,
    '7d': 7 * 24 * 3600_000,
    '30d': 30 * 24 * 3600_000,
};

const UUID_PATTERN = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

export function isUuid(value: string): boolean {
    return UUID_PATTERN.test(value.trim());
}

export interface AdminJobFilter {
    status: AnsibleJobStatus | null,
    resourceId: string,
    user: string,
    since: SinceRange,
}

export type AdminNoticeKind =
    'pull-started' | 'pull-success' | 'pull-failed' | 'pull-conflict' | 'pull-not-allowed' | 'pull-unavailable' | 'pull-error';

export interface AdminNotice {
    id: number,
    kind: AdminNoticeKind,
    image: string,
    detail?: string,
}

export interface AnsibleAdminStoreState {
    apiState: number,
    jobs: AnsibleJobDTO[],
    status: AnsibleServiceStatusDTO | null,
    images: AnsibleImageDTO[],
    filter: AdminJobFilter,
    watchedImages: string[],
    notice: AdminNotice | null,
}

let pollTimer: ReturnType<typeof setInterval> | null = null;
let pullTimer: ReturnType<typeof setInterval> | null = null;
let noticeCounter = 0;

export const useAnsibleAdminStore = defineStore('ansibleAdminStore', {
    state: (): AnsibleAdminStoreState => ({
        apiState: ApiState.INIT,
        jobs: [],
        status: null,
        images: [],
        filter: {status: null, resourceId: '', user: '', since: '24h'},
        watchedImages: [],
        notice: null,
    }),

    actions: {
        async loadStatus() {
            try {
                this.status = (await AnsibleServiceClient.adminApi.getStatus()).data ?? null;
            } catch (e) {
                logRequestError(e);
                throw e;
            }
        },

        async loadImages() {
            try {
                this.images = (await AnsibleServiceClient.adminApi.getImages()).data ?? [];
            } catch (e) {
                logRequestError(e);
                throw e;
            }
        },

        async loadAdminJobs(filter: AdminJobFilter = this.filter) {
            this.filter = {...filter};
            const resourceId = filter.resourceId.trim();
            const user = filter.user.trim();
            const since = filter.since === 'all'
                ? undefined
                : new Date(Date.now() - SINCE_MS[filter.since]).toISOString();
            try {
                const result = await AnsibleServiceClient.jobsApi.getJobs(
                    resourceId && isUuid(resourceId) ? resourceId : undefined,
                    filter.status ?? undefined,
                    user || undefined,
                    since);
                this.jobs = [...(result.data ?? [])].sort(
                    (a, b) => new Date(b.createdAt ?? 0).getTime() - new Date(a.createdAt ?? 0).getTime());
            } catch (e) {
                logRequestError(e);
                throw e;
            }
        },

        async cancelJob(jobId: string) {
            await AnsibleServiceClient.jobsApi.cancelJob(jobId);
            await this.loadAdminJobs();
        },

        async refreshAll() {
            this.apiState = this.apiState === ApiState.INIT ? ApiState.LOADING : ApiState.UPDATING;
            const results = await Promise.allSettled([this.loadAdminJobs(), this.loadStatus(), this.loadImages()]);
            const failed = results.every(r => r.status === 'rejected');
            this.apiState = failed ? ApiState.ERROR : ApiState.LOADED;
        },

        /** Starts the periodic refresh; to be called when the admin page is shown. */
        startPolling() {
            this.refreshAll().catch(() => undefined);
            if (pollTimer === null) {
                pollTimer = setInterval(() => {
                    this.refreshAll().catch(() => undefined);
                }, POLL_INTERVAL_MS);
            }
        },

        /** Stops all timers; to be called when the admin page is left. */
        stopPolling() {
            if (pollTimer !== null) {
                clearInterval(pollTimer);
                pollTimer = null;
            }
            if (pullTimer !== null) {
                clearInterval(pullTimer);
                pullTimer = null;
            }
            this.watchedImages = [];
        },

        pushNotice(kind: AdminNoticeKind, image: string, detail?: string) {
            this.notice = {id: ++noticeCounter, kind, image, detail};
        },

        async pullImage(image: string) {
            try {
                await AnsibleServiceClient.adminApi.pullImage({image});
            } catch (e) {
                logRequestError(e);
                const response = (e as AxiosError<{message?: string}> | undefined)?.response;
                const code = response?.status;
                const kind: AdminNoticeKind =
                    code === 409 ? 'pull-conflict'
                        : code === 400 ? 'pull-not-allowed'
                            : code === 503 ? 'pull-unavailable'
                                : 'pull-error';
                this.pushNotice(kind, image, response?.data?.message);
                if (code === 409) {
                    this.watchPull(image);
                }
                return;
            }
            this.pushNotice('pull-started', image);
            this.watchPull(image);
        },

        /** Polls the images every 3 s until none of the watched images is pulling any more. */
        watchPull(image: string) {
            if (!this.watchedImages.includes(image)) {
                this.watchedImages.push(image);
            }
            // reflect the running pull immediately
            this.images = this.images.map(i => i.image === image ? {...i, pulling: true} : i);
            if (pullTimer === null) {
                pullTimer = setInterval(() => {
                    this.checkWatchedPulls().catch(() => undefined);
                }, PULL_POLL_INTERVAL_MS);
            }
        },

        async checkWatchedPulls() {
            await this.loadImages();
            for (const name of [...this.watchedImages]) {
                const image = this.images.find(i => i.image === name);
                if (image && image.pulling) {
                    continue;
                }
                this.watchedImages = this.watchedImages.filter(n => n !== name);
                if (image?.lastPullError) {
                    this.pushNotice('pull-failed', name, image.lastPullError);
                } else {
                    this.pushNotice('pull-success', name);
                }
            }
            if (this.watchedImages.length === 0 && pullTimer !== null) {
                clearInterval(pullTimer);
                pullTimer = null;
            }
        },
    }
});
