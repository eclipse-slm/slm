import axios from 'axios';

export type LocationLevel = 'SITE' | 'AREA' | 'LINE';

export interface DeviceLocation {
    id: string;
    name: string;
    parentId?: string | null;
    level?: LocationLevel | null;
}

const BASE = '/resource-management/resources/locations';

/** Locations form a tree. Parent and level are always sent, an empty value means none. */
export default {
    async create(location: Omit<DeviceLocation, 'id'>): Promise<DeviceLocation> {
        const {name, parentId, level} = location;
        return (await axios.post(BASE, null, {params: {name, parentId: parentId || undefined, level: level || undefined}})).data;
    },
    async update({id, name, parentId, level}: DeviceLocation): Promise<DeviceLocation> {
        return (await axios.put(`${BASE}/${id}`, null, {params: {name, parentId: parentId ?? '', level: level ?? ''}})).data;
    },
    async remove(id: string): Promise<void> {
        await axios.delete(BASE, {params: {id}});
    },
};
