import {describe, expect, it} from 'vitest';
import {jobAction, jobSubject} from '@/utils/jobName';

const ID = '71aabc23-5f0e-4c9e-8a53-0f1f3b1c2d3e';

describe('jobAction', () => {
    it('comes from the correlation, whatever the playbook is called', () => {
        expect(jobAction({correlation: {type: 'SERVICE_UPDATE'}, playbook: 'deploy.yml'})).toBe('update');
        expect(jobAction({correlation: {type: 'PROFILER_RUN'}, playbook: 'main.yml'})).toBe('profile');
    });

    it('falls back to the playbook', () => {
        expect(jobAction({playbook: 'playbooks/uninstall.yaml'})).toBe('remove');
        expect(jobAction({playbook: 'main.yml'})).toBe('run');
        expect(jobAction({})).toBe('run');
    });
});

describe('jobSubject', () => {
    it('is the capability of the service name', () => {
        expect(jobSubject({correlation: {type: 'CAPABILITY_INSTALL'}, serviceName: `docker_swarm_${ID}`})).toBe('Docker swarm');
        expect(jobSubject({serviceName: `k3s_${ID}`})).toBe('k3s');
    });

    it('is the repository without a service name', () => {
        expect(jobSubject({repo: 'https://github.com/eclipse-slm/slm-pr-hardware.git'})).toBe('Hardware');
        expect(jobSubject({repo: 'https://github.com/eclipse-slm/slm-dc-k3s-single/'})).toBe('k3s single');
        expect(jobSubject({})).toBeUndefined();
    });

    it('does not name the host capability as the service', () => {
        expect(jobSubject({correlation: {type: 'SERVICE_DEPLOY'}, serviceName: `docker_${ID}`})).toBeUndefined();
    });
});
