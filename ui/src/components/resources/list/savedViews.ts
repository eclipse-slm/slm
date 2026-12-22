import {computed, ref, watch, type Ref} from 'vue';
import type {DeviceFilter, DeviceSort} from '@/api/resource-management/resourceQueryApi';
import {FILTER_KEYS, sameFilter, withExtensions} from '@/components/resources/list/deviceListQuery';

export interface SavedView {
    name: string;
    filter: DeviceFilter;
    sort?: DeviceSort;
    direction?: 'asc' | 'desc';
}

const VERSION = 1;
const storageKey = (userId: string) => `slm.deviceViews.${userId}`;

/** Views of the user from the storage of the browser; anything unknown or damaged is left out. */
export function readViews(stored: string | null): SavedView[] {
    try {
        const {version, views} = JSON.parse(stored ?? '');
        if (version !== VERSION || !Array.isArray(views)) {
            return [];
        }
        return views.filter(view => typeof view?.name === 'string' && view.filter).map(({name, filter, sort, direction}) => ({
            name,
            filter: withExtensions(Object.fromEntries(FILTER_KEYS.filter(key => typeof filter[key] === 'string').map(key => [key, filter[key]])), filter.extensions),
            sort,
            direction,
        }));
    } catch {
        return [];
    }
}

/** Filters saved under a name. They are kept in this browser, separately for each user, without any device data. */
export function useSavedViews(userId: Ref<string | undefined>) {
    const views = ref<SavedView[]>([]);

    watch(userId, id => {
        views.value = id ? readViews(localStorage.getItem(storageKey(id))) : [];
    }, {immediate: true});

    function store() {
        if (userId.value) {
            try {
                localStorage.setItem(storageKey(userId.value), JSON.stringify({version: VERSION, views: views.value}));
            } catch {
                // Storage full or blocked: the view is kept until the page is reloaded
            }
        }
    }

    function save(view: SavedView) {
        views.value = [...views.value.filter(({name}) => name !== view.name), view];
        store();
    }

    function remove(name: string) {
        views.value = views.value.filter(view => view.name !== name);
        store();
    }

    const viewOf = computed(() => (filter: DeviceFilter) => views.value.find(view => sameFilter(view.filter, filter)));

    return {views, save, remove, viewOf};
}
