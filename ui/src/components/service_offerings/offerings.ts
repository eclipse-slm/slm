import type {ServiceOfferingDTOApi} from '@/api/service-management/client';

interface Version { id?: string, version?: string, created?: string }

export interface OfferingFilter {
    text: string;
    categoryIds: number[];
    vendorId: string | null;
}

export const NO_FILTER: OfferingFilter = {text: '', categoryIds: [], vendorId: null};

export function filterOfferings(offerings: ServiceOfferingDTOApi[], {text, categoryIds, vendorId}: OfferingFilter): ServiceOfferingDTOApi[] {
    const search = (text ?? '').trim().toLowerCase();
    return offerings.filter(offering =>
        (!search || [offering.name, offering.shortDescription].some(value => value?.toLowerCase().includes(search)))
        && (categoryIds.length === 0 || categoryIds.includes(offering.serviceCategoryId as number))
        && (!vendorId || offering.serviceVendorId === vendorId));
}

/** Versions of an offering, the newest first. */
export function versionsByDate<T extends Version>(versions?: T[] | null): T[] {
    return [...(versions ?? [])].sort((a, b) => new Date(b.created ?? 0).getTime() - new Date(a.created ?? 0).getTime());
}
