import type {MatchingResourceDTO, ServiceOfferingVersionDTOApi} from '@/api/service-management/client';

/** Device or cluster that meets the requirements of the ordered version. */
export interface OrderTarget {
    id: string;
    capabilityServiceId?: string;
    cluster: boolean;
}

/** One target per resource, devices first. A resource with several suitable capabilities uses the first one. */
export function toTargets(matching: MatchingResourceDTO[]): OrderTarget[] {
    const targets = new Map<string, OrderTarget>();
    matching.forEach(({resourceId, capabilityServiceId, cluster}) => {
        if (resourceId && !targets.has(resourceId)) {
            targets.set(resourceId, {id: resourceId, capabilityServiceId, cluster: Boolean(cluster)});
        }
    });
    return [...targets.values()].sort((a, b) => Number(a.cluster) - Number(b.cluster));
}

/** Values of all service options in the form of the order request. */
export function optionValues(version: ServiceOfferingVersionDTOApi) {
    return (version.serviceOptionCategories ?? []).flatMap(category => category.serviceOptions ?? []).map(option => ({
        serviceOptionId: option.relation === '' ? option.key : `${option.relation}|${option.key}`,
        value: option.defaultValue,
    }));
}
