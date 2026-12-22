import {defineStore} from 'pinia';
import resourceQueryApi, {MAX_LOOKUP_IDS, type DeviceName} from '@/api/resource-management/resourceQueryApi';
import logRequestError from '@/api/restApiHelper';

/** Ids asked for in the same moment, e.g. by the rows of a table, go into one request. */
const COLLECT_MS = 20;

let pending = new Set<string>();
let timer: ReturnType<typeof setTimeout> | undefined;

/**
 * Names of devices by id. Asking for a name loads it if necessary, so pages that only show names do not need the list of
 * all devices.
 */
export const useDeviceNamesStore = defineStore('deviceNamesStore', {
    state: () => ({
        /** null: asked for, but unknown or not accessible */
        devices: {} as Record<string, DeviceName | null>,
    }),

    getters: {
        /** Name of the device, its address, or undefined as long as it is not known. */
        nameOf() {
            return (id?: string | null): string | undefined => {
                if (!id) {
                    return undefined;
                }
                const device = this.devices[id];
                if (device === undefined) {
                    this.request([id]);
                }
                return device?.hostname || device?.ip || undefined;
            };
        },
    },

    actions: {
        request(ids: string[]) {
            ids.filter(id => id && this.devices[id] === undefined).forEach(id => pending.add(id));
            if (pending.size > 0 && timer === undefined) {
                timer = setTimeout(() => this.load(), COLLECT_MS);
            }
        },

        /** Loads the names that are not known yet; use nameOf afterwards. */
        async ensure(ids: string[]) {
            await this.fetch([...new Set(ids)].filter(id => id && this.devices[id] === undefined));
        },

        async load() {
            const ids = [...pending];
            pending = new Set();
            timer = undefined;
            await this.fetch(ids);
        },

        async fetch(ids: string[]) {
            for (let i = 0; i < ids.length; i += MAX_LOOKUP_IDS) {
                const part = ids.slice(i, i + MAX_LOOKUP_IDS);
                try {
                    const found = await resourceQueryApi.lookup(part);
                    this.$patch(state => {
                        part.forEach(id => {
                            state.devices[id] = null;
                        });
                        found.forEach(device => {
                            state.devices[device.id] = device;
                        });
                    });
                } catch (e) {
                    logRequestError(e);
                }
            }
        },

        remember(devices: DeviceName[]) {
            this.$patch(state => devices.forEach(({id, hostname, ip}) => {
                state.devices[id] = {id, hostname, ip};
            }));
        },

        /** After a change or deletion of a device. */
        forget(id: string) {
            delete this.devices[id];
        },
    },
});
