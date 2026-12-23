import {app} from '@/app/appInstance';

import router from './pages/router';
import 'material-design-icons-iconfont/dist/material-design-icons.css';
import setupTokenInterceptor from '@/utils/tokenInterceptor';
import VueKeycloakJs from '@dsb-norge/vue-keycloak-js'
import {useToast} from '@/utils/toast';
import 'vue-toast-notification/dist/theme-sugar.css';
import enums from 'vue-enums';
import moment from 'moment';

import {Chart, registerables} from 'chart.js';
import {createVuetify} from "vuetify";
import {vuetifyOptions} from "@/app/vuetifyOptions";
import cors from "cors";
import NotificationServiceWebsocketClient from "@/api/notification-service/notificationServiceWebsocketClient";

// Fonts and icons are part of the build: installations run without internet access
import '@fontsource-variable/geist';
import '@fontsource-variable/geist-mono';
import '@mdi/font/css/materialdesignicons.css';
import 'vuetify/styles';
import '@/design/slm.scss';
import upperFirst from 'lodash/upperFirst';
import camelCase from 'lodash/camelCase';

import NoItemAvailableNote from "@/components/base/NoItemAvailableNote.vue";
import {createPinia} from 'pinia';
import {useUserStore} from "@/stores/userStore";
import {useServiceOfferingsStore} from "@/stores/serviceOfferingsStore";
import {useServiceInstancesStore} from "@/stores/serviceInstancesStore";
import {useProviderStore} from "@/stores/providerStore";
import {useResourceDevicesStore} from "@/stores/resourceDevicesStore";
import {useResourceClustersStore} from "@/stores/resourceClustersStore";
import {useDiscoveryStore} from "@/stores/discoveryStore";
import {useNotificationStore} from "@/stores/notificationStore";
import {useJobsStore} from "@/stores/jobsStore";
import piniaPluginPersistedstate from 'pinia-plugin-persistedstate';
import * as yup from "yup";
import i18nInstance from '@/utils/i18n'
import customizeApp from "@/customization/customizeApp";
import yupValidateIPv4 from "@/utils/yup.custom";
import {VueKeycloakInstance} from "@dsb-norge/vue-keycloak-js/dist/types";
import {useEnvStore} from "@/stores/environmentStore";
import updateToken from "@/utils/updateToken";
import {useCapabilitiesStore} from "@/stores/capabilitiesStore";

console.log("App Mode: " + import.meta.env.MODE)

const pinia = createPinia();
pinia.use(piniaPluginPersistedstate);
app.use(pinia);

const envStore = useEnvStore();

const components = import.meta.glob('@/components/base/*.vue');
for (const path in components) {
    components[path]().then((module) => {
        const componentName = upperFirst(
            camelCase(path.replace(/^.*[\\\/]/, '').replace(/\.\w+$/, ''))
        );
        app.component(`Base${componentName}`, module.default);
    });
}

app.component('NoItemAvailableNote', NoItemAvailableNote);

// keycloak-js strips the login callback parameters (#state=...&code=...) from the URL, but the router's initial
// navigation started before that and writes the original URL back. Remove them once the router is ready.
const OIDC_CALLBACK_PARAMS = /(^#|&)(state|session_state|code|iss|error)=/;
function removeOidcCallbackParamsFromUrl() {
    router.isReady().then(() => {
        const route = router.currentRoute.value;
        if (OIDC_CALLBACK_PARAMS.test(route.hash)) {
            router.replace({ path: route.path, query: route.query, hash: '' });
        }
    });
}

app.use(VueKeycloakJs, {
    init: {
        onLoad: 'login-required',
        checkLoginIframe: false,
    },
    config: {
        url: envStore.keycloakUrl,
        realm: envStore.keycloakRealm,
        clientId: envStore.keycloakClientId,
    },
    // Without an explicit redirectUri keycloak-js sends location.href as post_logout_redirect_uri.
    // Keycloak rejects URIs carrying OIDC callback parameters ("Invalid redirect uri"), so use the UI root.
    logout: {
        redirectUri: window.location.origin + import.meta.env.BASE_URL,
    },
    onInitError(error, keycloakError) {
        console.error('Keycloak init error', error, keycloakError);
    },
    onReady () {
        removeOidcCallbackParamsFromUrl();
        updateToken();
        setupTokenInterceptor();

        // Connect to notification service via WebSocket
        NotificationServiceWebsocketClient.connect();

        // Update stores
        const userStore = useUserStore();
        const serviceOfferingsStore = useServiceOfferingsStore();
        const serviceInstancesStore = useServiceInstancesStore();
        const providerStore = useProviderStore();
        const resourceDevicesStore = useResourceDevicesStore();
        const resourceClustersStore = useResourceClustersStore();
        const capabilitiesStore = useCapabilitiesStore();
        const discoveryStore = useDiscoveryStore();
        const notificationStore = useNotificationStore();
        const jobsStore = useJobsStore();

        Promise.all([
            userStore.updateStore(),
            serviceOfferingsStore.updateStore(),
            serviceInstancesStore.updateStore(),
            providerStore.updateStore(),
            resourceDevicesStore.updateStore(),
            resourceClustersStore.updateStore(),
            capabilitiesStore.updateStore(),
            discoveryStore.updateStore(),
            notificationStore.updateStore(),
            jobsStore.updateStore(),
        ]).then(() => {
            console.log('All stores loaded successfully');
        }).catch((err) => {
            console.error('Error loading stores:', err);
        });
    },
});

//  Allow usage of this.$keycloak in components
declare module '@vue/runtime-core' {
    interface ComponentCustomProperties  {
        $keycloak: VueKeycloakInstance
    }
}

Chart.register(...registerables);

app.config.globalProperties.moment = moment;

app.use(enums);


const vuetify = createVuetify(vuetifyOptions);
app.use(vuetify);

app.use(cors)

app.use(router);



app.use(i18nInstance);

// Global $toast for templates and the Options API; escapes the message like every useToast() (see utils/toast.ts)
app.config.globalProperties.$toast = useToast({
    position: 'bottom-right',
    duration: 5000,
    dismissible: true,
});

customizeApp(app);
app.mount('#app');

yup.addMethod(yup.string, 'ipv4', yupValidateIPv4);

// Kept for backward compatibility; import `globals` from '@/app/appInstance' instead.
export { globals } from '@/app/appInstance'
