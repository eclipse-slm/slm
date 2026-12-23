import type {AutonomyPolicySpec} from "@/api/service-management/client";
import {useTargetNames} from "@/components/services/useTargetNames";
import {useServiceInstancesStore} from "@/stores/serviceInstancesStore";
import {useServiceOfferingsStore} from "@/stores/serviceOfferingsStore";

/** Readable names of the devices, services and offerings in the scope of a policy. */
export function usePolicyNames() {
    const instancesStore = useServiceInstancesStore();
    const offeringsStore = useServiceOfferingsStore();
    const {targetName} = useTargetNames();

    function load() {
        if (instancesStore.services.length === 0) {
            instancesStore.getServices();
        }
        if (offeringsStore.serviceOfferings.length === 0) {
            offeringsStore.getServiceOfferings();
        }
    }

    const offeringName = (id?: string) => offeringsStore.serviceOfferingById(id)?.name ?? id ?? '';

    function instanceName(id: string) {
        const instance = instancesStore.services.find(service => service.id === id);
        return instance ? `${offeringName(instance.serviceOfferingId)} @ ${targetName(instance.resourceId)} (${id.substring(0, 8)})` : id;
    }

    const scopeNames = (spec?: AutonomyPolicySpec) => ({
        devices: (spec?.scope?.resourceIds ?? []).map(id => targetName(id)),
        services: (spec?.scope?.serviceInstanceIds ?? []).map(instanceName),
        offerings: (spec?.scope?.serviceOfferingIds ?? []).map(offeringName),
    });

    return {load, offeringName, instanceName, scopeNames};
}
