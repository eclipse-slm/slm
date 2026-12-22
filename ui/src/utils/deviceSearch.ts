import {computed, type Ref} from 'vue';
import {useResourceDevicesStore} from '@/stores/resourceDevicesStore';

/** Devices whose name or address contains the text. */
export function useDeviceSearch(query: Ref<string>, limit: number) {
    const store = useResourceDevicesStore();
    const devices = computed(() => {
        const text = query.value.trim().toLowerCase();
        if (!text) {
            return [];
        }
        return (store.resources ?? [])
            .filter(device => [device.hostname, device.ip].some(value => value?.toLowerCase().includes(text)))
            .slice(0, limit);
    });
    return {devices};
}
