import type {OfferingDependencyViolation} from "@/api/service-management/client";

/** Minimal shape of the service instances API used here (the generated client). */
export interface VersionChangeDependencyCheckApi {
    checkServiceInstanceVersionChangeDependencies: (serviceInstanceId: string, targetServiceOfferingVersionId: string)
        => Promise<{ data?: OfferingDependencyViolation[] | null }>;
}

/**
 * Messages of the dependencies between service offerings that an update or rollback of the instance to the version
 * would violate (both directions). The service management runs the same check when the change is requested; this is
 * only a warning in advance, so a failing check yields no warnings instead of an error.
 */
export async function versionChangeDependencyWarnings(api: VersionChangeDependencyCheckApi, serviceInstanceId: string,
                                                      targetServiceOfferingVersionId: string): Promise<string[]> {
    try {
        const response = await api.checkServiceInstanceVersionChangeDependencies(serviceInstanceId,
            targetServiceOfferingVersionId);
        return (response.data ?? []).map(violation => violation.message ?? '').filter(message => message !== '');
    } catch {
        return [];
    }
}
