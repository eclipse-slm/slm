import type {ChangeRequestCreateRequest} from "@/api/service-management/client";
import type {GatedResourceJob} from "@/api/resource-management/client";

/** State of a job on a resource under change control: it starts only after its change request was approved. */
export const AWAITING_APPROVAL = 'AWAITING_APPROVAL';

export function isAwaitingApproval(job?: GatedResourceJob | null): boolean {
    return (job?.state as string | undefined) === AWAITING_APPROVAL;
}

/** The change request for a job that awaits approval; what it changes is read by the server from the job itself. */
export function changeRequestDraftOf(job: GatedResourceJob, jobType: string): ChangeRequestCreateRequest {
    return {
        action: job.kind === 'FIRMWARE_UPDATE' ? 'FIRMWARE_UPDATE' : 'RESOURCE_JOB',
        targetRef: `resource-job:${job.id}`,
        title: [jobType, job.subject, job.toVersion].filter(part => !!part).join(' '),
    } as ChangeRequestCreateRequest;
}
