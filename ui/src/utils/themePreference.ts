import {computed, watch} from 'vue';
import {usePreferredDark, useStorage} from '@vueuse/core';
import {useTheme} from 'vuetify';

export type ThemePreference = 'system' | 'light' | 'dark';

/** Colour mode chosen in this browser; `system` follows the setting of the operating system. */
export const themePreference = useStorage<ThemePreference>('slm-theme', 'system');

const prefersDark = usePreferredDark();

export const themeName = computed<'light' | 'dark'>(() => {
    if (themePreference.value === 'light' || themePreference.value === 'dark') {
        return themePreference.value;
    }
    return prefersDark.value ? 'dark' : 'light';
});

/** Applies the preference to Vuetify; called once by the frame of the application. */
export function useThemePreference() {
    const theme = useTheme();
    watch(themeName, name => theme.change(name), {immediate: true});
}
