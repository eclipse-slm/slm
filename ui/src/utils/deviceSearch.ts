import {ref, watch, type Ref} from 'vue';
import {useDebounceFn} from '@vueuse/core';
import resourceQueryApi, {type DeviceFilter, type DeviceItem} from '@/api/resource-management/resourceQueryApi';
import logRequestError from '@/api/restApiHelper';
import {useDeviceNamesStore} from '@/stores/deviceNamesStore';

/** Devices matching the text, searched by the server while typing. With `whenEmpty` an empty text lists the first devices. */
export function useDeviceSearch(query: Ref<string>, limit: number, options: {whenEmpty?: boolean, filter?: Ref<DeviceFilter>} = {}) {
    const names = useDeviceNamesStore();
    const devices = ref<DeviceItem[]>([]);
    const total = ref(0);
    const loading = ref(false);
    let controller: AbortController | undefined;

    const search = useDebounceFn(async () => {
        controller?.abort();
        const q = (query.value ?? '').trim();
        if (!q && !options.whenEmpty) {
            devices.value = [];
            return;
        }
        const current = controller = new AbortController();
        loading.value = true;
        try {
            const page = await resourceQueryApi.query({...options.filter?.value, q, size: limit}, current.signal);
            names.remember(page.items);
            devices.value = page.items;
            total.value = page.total;
        } catch (e) {
            if (!current.signal.aborted) {
                logRequestError(e);
            }
        } finally {
            if (controller === current) {
                loading.value = false;
            }
        }
    }, 200);

    watch([query, () => options.filter?.value], () => search(), {immediate: true, deep: true});

    return {devices, total, loading};
}
