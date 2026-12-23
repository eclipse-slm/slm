import {computed} from 'vue';
import {useI18n} from 'vue-i18n';
import {defaultNavigation, resolveNavItems, visibleNavItems} from '@/app/navigation';
import customizeNavigation from '@/customization/customizeNavigation';
import {useUserStore} from '@/stores/userStore';

/** Entries of the menu for the current user. */
export function useNavigation() {
    const {t} = useI18n();
    const userStore = useUserStore();
    const items = computed(() => visibleNavItems(resolveNavItems(
        customizeNavigation(defaultNavigation),
        {roles: userStore.userRoles, isDeveloper: userStore.mayManageOfferings},
        key => t(key),
    )));
    return {items};
}
