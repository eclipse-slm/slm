import type {AnsibleJobDTO} from '@/api/ansible-service/client';

export interface JobDay {
    date: Date;
    succeeded: number;
    failed: number;
}

const isFailed = (job: AnsibleJobDTO) => job.status === 'FAILED' || job.status === 'TIMED_OUT';
const endOf = (job: AnsibleJobDTO) => new Date(job.finishedAt ?? job.createdAt ?? 0);
const startOfDay = (date: Date, offset = 0) => new Date(date.getFullYear(), date.getMonth(), date.getDate() + offset);

/** Finished jobs per calendar day, the last `days` days including today. */
export function jobsPerDay(jobs: AnsibleJobDTO[], days: number, now = new Date()): JobDay[] {
    return Array.from({length: days}, (_, index) => {
        const date = startOfDay(now, index - days + 1);
        const next = startOfDay(now, index - days + 2);
        const ended = jobs.filter(job => endOf(job) >= date && endOf(job) < next);
        return {date, succeeded: ended.filter(({status}) => status === 'SUCCESSFUL').length, failed: ended.filter(isFailed).length};
    });
}

export function failedToday(jobs: AnsibleJobDTO[], now = new Date()): AnsibleJobDTO[] {
    return jobs.filter(job => isFailed(job) && endOf(job) >= startOfDay(now));
}
