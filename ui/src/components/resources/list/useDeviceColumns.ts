import {useLocalStorage} from '@vueuse/core';
import {computed} from 'vue';
import {deviceExtensions} from '@/customization/devices';

const CORE_COLUMNS = ['product', 'location', 'capabilities', 'firmware'];

// Kept in this browser; read as text so that a damaged entry cannot break the page
const storedHidden = useLocalStorage<string>('slm.deviceColumns.hidden', '');
const storedOrder = useLocalStorage<string>('slm.deviceColumns.order', '');

/** Known keys in the stored order, followed by the columns added since. */
export function orderColumns(known: string[], stored: string): string[] {
    const kept = [...new Set(stored.split(','))].filter(key => known.includes(key));
    return [...kept, ...known.filter(key => !kept.includes(key))];
}

/** Columns of the device list in the order of the user. The device itself always comes first and is always shown. */
export function useDeviceColumns() {
    const titleKeys = new Map([
        ...CORE_COLUMNS.map(key => [key, `devices.${key}`] as const),
        ...deviceExtensions.columns.map(({key, titleKey}) => [key, titleKey] as const),
    ]);
    const hidden = computed(() => storedHidden.value.split(',').filter(key => titleKeys.has(key)));
    const order = computed(() => orderColumns([...titleKeys.keys()], storedOrder.value));
    const columns = computed(() => order.value.map(key => ({key, titleKey: titleKeys.get(key)!, hidden: hidden.value.includes(key)})));

    function toggle(key: string) {
        storedHidden.value = (hidden.value.includes(key) ? hidden.value.filter(k => k !== key) : [...hidden.value, key]).join(',');
    }

    function move(key: string, by: -1 | 1) {
        const next = [...order.value];
        const from = next.indexOf(key);
        next.splice(from + by, 0, ...next.splice(from, 1));
        storedOrder.value = next.join(',');
    }

    function reset() {
        storedHidden.value = '';
        storedOrder.value = '';
    }

    return {columns, toggle, move, reset};
}
