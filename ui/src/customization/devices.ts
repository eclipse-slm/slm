import type {Component} from 'vue';
import type {DeviceItem} from '@/api/resource-management/resourceQueryApi';
import type {RowAction} from '@/components/tables/rowActions';

/** Column of the device list; the component gets the device as `device`. */
export interface DeviceColumn {
    key: string;
    titleKey: string;
    component: Component;
    /** Sort key of the device query of the server; without it the column cannot be sorted. */
    sort?: string;
    /** Direction of the first click on the title, default: asc. */
    firstDirection?: 'asc' | 'desc';
}

/** Further filter of the device list. The server has to know it, its numbers come with the facets of the device query. */
export interface DeviceListFilter {
    /** Key of the filter on the server, also its parameter in the URL of the list. */
    key: string;
    titleKey: string;
    /** All values the server knows. */
    values: string[];
    /** i18n key of a value */
    valueKey: (value: string) => string;
}

/** Tab of the device page; the component gets `resourceId` and `resource`. */
export interface DeviceTab {
    key: string;
    titleKey: string;
    component: Component;
    visible?: (device: DeviceItem) => boolean;
}

/** Action for the selected devices; the component is a dialog with `show` and `resourceIds`, it emits `closed` and `done`. */
export interface DeviceBulkAction {
    key: string;
    titleKey: string;
    icon: string;
    component: Component;
}

export interface DeviceExtensions {
    columns: DeviceColumn[];
    filters?: DeviceListFilter[];
    tabs: DeviceTab[];
    bulkActions: DeviceBulkAction[];
    /** Further entries of the actions menu of a device; `openTab` opens the device page with that tab. */
    rowActions: (device: DeviceItem, openTab: (tab: string) => void) => RowAction[];
    /** Called with the devices of each loaded page, e.g. to load the data of an own column. */
    onPageLoaded?: (ids: string[]) => void;
}

/** Extension point: overlay this file to add columns, filters, tabs and actions to the device pages. */
export const deviceExtensions: DeviceExtensions = {
    columns: [],
    tabs: [],
    bulkActions: [],
    rowActions: () => [],
};
