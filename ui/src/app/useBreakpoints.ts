import {useMediaQuery} from '@vueuse/core';

const mobile = useMediaQuery('(max-width: 760px)');
const narrow = useMediaQuery('(max-width: 1100px)');

/** Widths at which the frame changes: bottom bar instead of the menu, collapsed menu. */
export function useBreakpoints() {
    return {mobile, narrow};
}
