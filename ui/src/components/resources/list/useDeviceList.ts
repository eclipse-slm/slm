import {computed, onScopeDispose, ref, watch} from 'vue';
import {useRoute, useRouter} from 'vue-router';
import {useDebounceFn} from '@vueuse/core';
import resourceQueryApi, {
    type DeviceFacets, type DeviceFilter, type DevicePage, type DeviceSort,
} from '@/api/resource-management/resourceQueryApi';
import logRequestError from '@/api/restApiHelper';
import {deviceExtensions} from '@/customization/devices';
import {filterFromQuery, isFiltered, queryFromFilter, requestFromQuery, sameFilter} from '@/components/resources/list/deviceListQuery';
import {useDeviceNamesStore} from '@/stores/deviceNamesStore';
import {useResourceDevicesStore} from '@/stores/resourceDevicesStore';

/** Changes of many devices at once lead to one reload, at the latest after RELOAD_MAX_WAIT_MS. */
const RELOAD_DELAY_MS = 1000;
const RELOAD_MAX_WAIT_MS = 5000;

/** One page of the devices; filter, sorting and page are part of the URL. */
export function useDeviceList() {
    const route = useRoute();
    const router = useRouter();
    const store = useResourceDevicesStore();
    const names = useDeviceNamesStore();
    const path = route.path;

    const page = ref<DevicePage>();
    const facets = ref<DeviceFacets>();
    const loading = ref(false);
    const failed = ref(false);
    let controller: AbortController | undefined;
    let facetsController: AbortController | undefined;

    const request = computed(() => requestFromQuery(route.query));
    const filter = computed(() => filterFromQuery(route.query));
    const filtered = computed(() => isFiltered(filter.value));

    /** The counts of the filters take longer than the page; the list neither waits for them nor fails with them. */
    async function loadFacets(of: DeviceFilter) {
        facetsController?.abort();
        const current = facetsController = new AbortController();
        try {
            const counts = await resourceQueryApi.facets(of, current.signal);
            if (facetsController === current) {
                facets.value = counts;
            }
        } catch (e) {
            if (!current.signal.aborted) {
                logRequestError(e);
            }
        }
    }

    async function load(withFacets = true) {
        controller?.abort();
        const current = controller = new AbortController();
        loading.value = true;
        if (withFacets) {
            void loadFacets(filter.value);
        }
        try {
            const result = await resourceQueryApi.query(request.value, current.signal);
            page.value = result;
            failed.value = false;
            names.remember(result.items);
            deviceExtensions.onPageLoaded?.(result.items.map(({id}) => id!));
            if (result.items.length === 0 && result.total > 0) {
                // The page no longer exists, e.g. after devices were deleted
                setPage(Math.ceil(result.total / result.size) - 1);
            }
        } catch (e) {
            if (!current.signal.aborted) {
                // The devices shown before stay visible
                failed.value = true;
                logRequestError(e);
            }
        } finally {
            if (controller === current) {
                loading.value = false;
            }
        }
    }

    const replace = (query: Record<string, string>) => router.replace({
        query: {...(route.query.view ? {view: route.query.view} : {}), ...query},
    });

    function setFilter(next: DeviceFilter) {
        return replace(queryFromFilter(next, request.value.sort, request.value.direction));
    }

    function setSort(sort: DeviceSort, direction: 'asc' | 'desc') {
        return replace(queryFromFilter(filter.value, sort, direction));
    }

    function setPage(index: number) {
        const query = queryFromFilter(filter.value, request.value.sort, request.value.direction);
        return replace(index > 0 ? {...query, page: String(index + 1)} : query);
    }

    watch(request, (next, previous) => {
        if (route.path === path) {
            const changed = !previous || !sameFilter(next, previous);
            if (changed || JSON.stringify(next) !== JSON.stringify(previous)) {
                load(changed);
            }
        }
    }, {immediate: true});

    const reload = useDebounceFn(() => load(), RELOAD_DELAY_MS, {maxWait: RELOAD_MAX_WAIT_MS});
    watch(() => store.revision, () => reload());
    onScopeDispose(() => {
        controller?.abort();
        facetsController?.abort();
    });

    return {page, facets, loading, failed, request, filter, filtered, load, setFilter, setSort, setPage};
}
