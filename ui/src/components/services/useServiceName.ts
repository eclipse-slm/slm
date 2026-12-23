import {useServiceOfferingsStore} from '@/stores/serviceOfferingsStore';
import type {ServiceInstance} from '@/api/service-management/client';

/** Name of a service: the name of its offering, as in the list of services. */
export function useServiceName() {
  const offeringsStore = useServiceOfferingsStore();
  return (service: ServiceInstance): string =>
    offeringsStore.serviceOfferingById(service.serviceOfferingId)?.name ?? service.metaData?.service_name ?? service.id!;
}
