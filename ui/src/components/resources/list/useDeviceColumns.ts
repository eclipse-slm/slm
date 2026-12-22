import {useLocalStorage} from '@vueuse/core';
import {computed} from 'vue';
import {deviceExtensions} from '@/customization/devices';

const CORE_COLUMNS = ['product', 'location', 'capabilities', 'firmware'];

// Kept in this browser; read as text so that a damaged entry cannot break the page
const stored = useLocalStorage<string>('slm.deviceColumns.hidden', '');

/** Columns of the device list the user has hidden. The device itself is always shown. */
export function useDeviceColumns() {
    const columns = [
        ...CORE_COLUMNS.map(key => ({key, titleKey: `devices.${key}`})),
        ...deviceExtensions.columns.map(({key, titleKey}) => ({key, titleKey})),
    ];
    const hidden = computed(() => stored.value.split(',').filter(key => columns.some(column => column.key === key)));

    function toggle(key: string) {
        stored.value = (hidden.value.includes(key) ? hidden.value.filter(k => k !== key) : [...hidden.value, key]).join(',');
    }

    return {columns, hidden, toggle};
}
