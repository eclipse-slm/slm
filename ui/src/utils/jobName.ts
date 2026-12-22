import type {AnsibleJobDTO} from '@/api/ansible-service/client';

export type JobAction = 'install' | 'remove' | 'deploy' | 'update' | 'check' | 'createCluster' | 'scaleCluster'
    | 'deleteCluster' | 'profile' | 'run';

type NamedJob = Pick<AnsibleJobDTO, 'correlation' | 'playbook' | 'repo' | 'serviceName'>;

// Set by the services that submit the jobs
const ACTION_BY_CORRELATION: Record<string, JobAction> = {
    CAPABILITY_INSTALL: 'install',
    CAPABILITY_UNINSTALL: 'remove',
    SERVICE_DEPLOY: 'deploy',
    SERVICE_UPDATE: 'update',
    SERVICE_UNDEPLOY: 'remove',
    SERVICE_CHECK: 'check',
    CLUSTER_CREATE: 'createCluster',
    CLUSTER_SCALE: 'scaleCluster',
    CLUSTER_DELETE: 'deleteCluster',
    PROFILER_RUN: 'profile',
};

const ACTION_BY_PLAYBOOK: Record<string, JobAction> = {
    install: 'install',
    uninstall: 'remove',
    undeploy: 'remove',
    deploy: 'deploy',
    update: 'update',
};

const UUID_SUFFIX = /_[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$/i;
const REPO_PREFIX = /^slm-([a-z]-)?(dc|cc|pr)-/;

export function jobAction(job: NamedJob): JobAction {
    const playbook = (job.playbook ?? '').split('/').pop()!.replace(/\.ya?ml$/, '').toLowerCase();
    return ACTION_BY_CORRELATION[job.correlation?.type ?? ''] ?? ACTION_BY_PLAYBOOK[playbook] ?? 'run';
}

/** True if the job works on a service; its service name is then the one of the capability that hosts the service. */
export function isServiceJob(job: NamedJob): boolean {
    return (job.correlation?.type ?? '').startsWith('SERVICE_');
}

/**
 * What the job works on, as far as the job itself tells: the capability of its service name (`docker_<uuid>`), otherwise
 * the name of the repository. Undefined for a job of a service, see isServiceJob.
 */
export function jobSubject(job: NamedJob): string | undefined {
    if (isServiceJob(job)) {
        return undefined;
    }
    const repository = (job.repo ?? '').replace(/\/+$/, '').split('/').pop()!.replace(/\.git$/, '').replace(REPO_PREFIX, '');
    const name = (job.serviceName ?? '').replace(UUID_SUFFIX, '') || repository;
    return name ? readable(name) : undefined;
}

function readable(name: string): string {
    const text = name.replace(/[_-]+/g, ' ').trim();
    // Names like k3s are written in lower case
    return /^[a-z]+(\s|$)/.test(text) ? text.charAt(0).toUpperCase() + text.slice(1) : text;
}
