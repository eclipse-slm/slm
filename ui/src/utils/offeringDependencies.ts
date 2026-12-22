import type {OfferingDependencyViolation} from "@/api/service-management/client";

/** Minimal shape of the service instances API used here (the generated client). */
export interface VersionChangeDependencyCheckApi {
    checkServiceInstanceVersionChangeDependencies: (serviceInstanceId: string, targetServiceOfferingVersionId: string)
        => Promise<{ data?: OfferingDependencyViolation[] | null }>;
}

/** Minimal shape of the service instances API used for the removal check (the generated client). */
export interface RemovalDependencyCheckApi {
    checkServiceInstanceRemovalDependencies: (serviceInstanceId: string)
        => Promise<{ data?: OfferingDependencyViolation[] | null }>;
}

/**
 * Messages of the dependent service instances that an undeployment of the instance would break. Only a warning in
 * advance (the service management checks again when the undeployment is requested), so a failing check yields no
 * warnings instead of an error.
 */
export async function removalDependencyWarnings(api: RemovalDependencyCheckApi,
                                                serviceInstanceId: string): Promise<string[]> {
    try {
        const response = await api.checkServiceInstanceRemovalDependencies(serviceInstanceId);
        return (response.data ?? []).map(violation => violation.message ?? '').filter(message => message !== '');
    } catch {
        return [];
    }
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
