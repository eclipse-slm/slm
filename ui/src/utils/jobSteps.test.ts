import {describe, expect, it} from 'vitest';
import type {AnsibleJobDTO} from '@/api/ansible-service/client';
import {jobCause, jobSteps} from '@/utils/jobSteps';

const job = (values: Record<string, unknown>) => values as AnsibleJobDTO;
const start = (counter: number, task: string) => ({counter, task, event: 'playbook_on_task_start'});

describe('jobSteps', () => {
    it('gives the result of every task and marks the last one as running', () => {
        const events = [
            {counter: 1, event: 'playbook_on_play_start'},
            start(2, 'Gathering Facts'), {counter: 3, task: 'Gathering Facts', event: 'runner_on_ok'},
            start(4, 'Install on Alpine'), {counter: 5, task: 'Install on Alpine', event: 'runner_on_skipped'},
            start(6, 'Install'),
        ];
        expect(jobSteps(events, job({status: 'RUNNING'})).map(step => step.state)).toEqual(['done', 'skipped', 'running']);
        expect(jobSteps(events, job({status: 'CANCELED'})).at(-1)?.state).toBe('stopped');
    });

    it('keeps a failure of one host and its output', () => {
        const events = [
            start(1, 'Install'),
            {counter: 2, task: 'Install', event: 'runner_on_failed', failed: true, stdout: 'fatal'},
            {counter: 3, task: 'Install', event: 'runner_on_ok'},
        ];
        expect(jobSteps(events, job({status: 'FAILED'}))).toEqual([{name: 'Install', state: 'failed', output: 'fatal'}]);
    });

    it('shows a task that runs twice as two steps, in the order of the counter', () => {
        const events = [start(3, 'Pull'), {counter: 2, task: 'Pull', event: 'runner_on_ok'}, start(1, 'Pull')];
        expect(jobSteps(events, job({status: 'RUNNING'})).map(step => step.state)).toEqual(['done', 'running']);
    });
});

describe('jobCause', () => {
    it('is undefined unless the job failed', () => {
        expect(jobCause(job({status: 'SUCCESSFUL'}))).toBeUndefined();
        expect(jobCause(job({status: 'CANCELED'}))).toBeUndefined();
    });

    it('recognizes known failures of a playbook', () => {
        const failed = {status: 'FAILED', errorCode: 'PLAYBOOK_FAILED'};
        expect(jobCause(job({...failed, errorMessage: 'Bind for 0.0.0.0:80 failed: port is already allocated'}))).toBe('PORT_IN_USE');
        expect(jobCause(job(failed), [{name: 'Pull', state: 'failed', output: 'no space left on device'}])).toBe('DISK_FULL');
        expect(jobCause(job({...failed, recap: {target: {unreachable: 1}}}))).toBe('DEVICE_UNREACHABLE');
        expect(jobCause(job(failed))).toBe('PLAYBOOK_FAILED');
    });

    it('uses the error code, and a general text for a new one', () => {
        expect(jobCause(job({status: 'FAILED', errorCode: 'IMAGE_PULL_FAILED'}))).toBe('IMAGE_PULL_FAILED');
        expect(jobCause(job({status: 'FAILED', errorCode: 'NEW_CODE'}))).toBe('INTERNAL_ERROR');
        expect(jobCause(job({status: 'TIMED_OUT'}))).toBe('TIMED_OUT');
    });
});
