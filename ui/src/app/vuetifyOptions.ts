import type {ThemeDefinition, VuetifyOptions} from 'vuetify';
import theme from '@/customization/theme';

type ThemeColors = Pick<ThemeDefinition, 'colors' | 'variables'>;

/** A customized theme.ts may still have the former shape `{colors, variables}`; it then applies to both modes. */
export function resolveThemes(custom: ThemeColors | {light: ThemeColors, dark: ThemeColors}): Record<'light' | 'dark', ThemeDefinition> {
    const modes = 'light' in custom ? custom : {light: custom, dark: custom};
    return {
        light: {dark: false, ...modes.light},
        dark: {dark: true, ...modes.dark},
    };
}

const FIELD = {variant: 'outlined', density: 'comfortable', color: 'secondary'} as const;

export const vuetifyOptions: VuetifyOptions = {
    theme: {
        defaultTheme: 'light',
        themes: resolveThemes(theme),
    },
    defaults: {
        VBtn: {variant: 'flat', rounded: 'lg'},
        VCard: {elevation: 0, border: true, rounded: 'lg'},
        VTextField: FIELD,
        VSelect: FIELD,
        VAutocomplete: FIELD,
        VCombobox: FIELD,
        VTextarea: FIELD,
        VFileInput: FIELD,
        VCheckbox: {color: 'secondary'},
        VRadioGroup: {color: 'secondary'},
        VSwitch: {color: 'secondary', inset: true},
        VTabs: {color: 'heading', sliderColor: 'accent'},
        VChip: {size: 'small', rounded: 'pill'},
        VAlert: {variant: 'tonal', rounded: 'lg'},
        VDataTable: {hover: true},
        VDataTableServer: {hover: true},
        VList: {rounded: 'lg'},
        VTooltip: {location: 'top'},
    },
};
