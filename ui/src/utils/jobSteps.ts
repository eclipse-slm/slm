import type {AnsibleJobDTO, AnsibleJobEventDTO} from '@/api/ansible-service/client';
import {isFinalJobStatus} from '@/utils/jobStatus';

export type JobStepState = 'done' | 'failed' | 'skipped' | 'running' | 'stopped';

export interface JobStep {
    name: string;
    state: JobStepState;
    /** Output of the failed task. */
    output?: string;
}

const TASK_START = ['playbook_on_task_start', 'playbook_on_handler_task_start'];
const TASK_DONE = ['runner_on_ok', 'runner_on_failed', 'runner_on_async_ok', 'runner_on_async_failed'];

/** The tasks of the playbook in the order they ran, with the result over all hosts. */
export function jobSteps(events: AnsibleJobEventDTO[], job: Pick<AnsibleJobDTO, 'status'>): JobStep[] {
    const steps: (Omit<JobStep, 'state'> & {state?: JobStepState})[] = [];
    [...events].sort((a, b) => (a.counter ?? 0) - (b.counter ?? 0)).forEach(({event = '', task, failed, stdout}) => {
        if (!task) {
            return;
        }
        let step = steps.at(-1);
        if (TASK_START.includes(event) || step?.name !== task) {
            step = {name: task};
            steps.push(step);
        }
        if (failed) {
            step.state = 'failed';
            step.output = stdout || step.output;
        } else if (step.state !== 'failed' && TASK_DONE.includes(event)) {
            // A failed task with ignore_errors is not marked as failed
            step.state = 'done';
        } else if (event === 'runner_on_skipped') {
            step.state ??= 'skipped';
        }
    });

    // A task without a result is running, or was interrupted by the end of the job
    const open: JobStepState = !isFinalJobStatus(job.status) ? 'running' : job.status === 'SUCCESSFUL' ? 'done' : 'stopped';
    return steps.map((step, index) => ({
        ...step,
        state: step.state ?? (index === steps.length - 1 ? open : 'done'),
    }));
}

/** Failures of a playbook that are known well enough to name the cause; others are described by their error code. */
const KNOWN_FAILURES: [string, RegExp][] = [
    ['PORT_IN_USE', /port is already allocated|address already in use/i],
    ['DISK_FULL', /no space left on device/i],
    ['DEVICE_UNREACHABLE', /UNREACHABLE!|failed to connect to the host via ssh/i],
];

const CAUSES = ['RESOURCE_NOT_FOUND', 'SECRET_ACCESS_DENIED', 'REPO_CLONE_FAILED', 'IMAGE_PULL_FAILED', 'IMAGE_NOT_ALLOWED',
    'PLAYBOOK_FAILED', 'TOKEN_ACCESS_NOT_SUPPORTED', 'INVALID_REQUEST', 'AUTHORIZATION_FAILED', 'DEPENDENCY_UNAVAILABLE',
    'SECRET_OUTPUT_NOT_CONFIGURED', 'SERVICE_RESTARTED', 'INTERNAL_ERROR'];

/** Key of the texts (jobs.cause.*) that explain why the job failed and what to do, undefined if it did not fail. */
export function jobCause(job: AnsibleJobDTO, steps: JobStep[] = []): string | undefined {
    if (job.status === 'TIMED_OUT') {
        return 'TIMED_OUT';
    }
    if (job.status !== 'FAILED' && !job.errorCode) {
        return undefined;
    }
    if (!job.errorCode || job.errorCode === 'PLAYBOOK_FAILED') {
        const unreachable = Object.values(job.recap ?? {}).some(host => (host.unreachable ?? 0) > 0);
        const text = [job.errorMessage, ...steps.map(step => step.output)].join('\n');
        const known = KNOWN_FAILURES.find(([, pattern]) => pattern.test(text))?.[0];
        return known ?? (unreachable ? 'DEVICE_UNREACHABLE' : 'PLAYBOOK_FAILED');
    }
    return CAUSES.includes(job.errorCode) ? job.errorCode : 'INTERNAL_ERROR';
}
