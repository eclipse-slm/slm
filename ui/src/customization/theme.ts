/**
 * Colours of the UI, one set per mode. Besides the Vuetify colours there are a few surfaces and inks of our own; each is
 * available as `rgb(var(--v-theme-<name>))` and as class `bg-<name>` / `text-<name>`.
 */
const light = {
    colors: {
        background: '#F5F9FB',
        surface: '#FFFFFF',
        'on-background': '#17262F',
        'on-surface': '#17262F',
        primary: '#004263',
        secondary: '#0A6FB3',
        accent: '#00A0E3',
        error: '#B42318',
        warning: '#8F5200',
        info: '#0A6FB3',
        success: '#15703A',
        disable: '#8A9BA5',

        heading: '#004263',
        muted: '#526570',
        line: '#DCE7EC',
        soft: '#F4F8FA',
        active: '#DAF2FD',
        'error-soft': '#FDEAE7',
        'warning-soft': '#FDF0DC',
        'success-soft': '#E4F5EA',
        navigation: '#004263',
        'chart-1': '#0A6FB3',
        'chart-2': '#D0392B',
        'chart-3': '#C97A12',
    },
    variables: {},
};

const dark = {
    colors: {
        background: '#0C161D',
        surface: '#13222C',
        'on-background': '#E6EFF4',
        'on-surface': '#E6EFF4',
        // Knob of a switch
        'surface-bright': '#E6EFF4',
        primary: '#00A0E3',
        'on-primary': '#04202E',
        secondary: '#5CC4F0',
        'on-secondary': '#04202E',
        accent: '#00A0E3',
        error: '#FF9D90',
        'on-error': '#33100C',
        warning: '#F3B765',
        'on-warning': '#2E1D05',
        info: '#5CC4F0',
        'on-info': '#04202E',
        success: '#6FD394',
        'on-success': '#07260F',
        disable: '#6F828D',

        heading: '#E6F5FC',
        muted: '#9DB1BD',
        line: '#263B48',
        soft: '#182A35',
        active: '#143B50',
        'error-soft': '#431F1D',
        'warning-soft': '#3B2C17',
        'success-soft': '#15352A',
        navigation: '#052A3D',
        'chart-1': '#2F8FD0',
        'chart-2': '#E0564A',
        'chart-3': '#CF8A2A',
    },
    variables: {},
};

export default {light, dark};
