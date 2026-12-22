import { defineStore } from 'pinia';
import { computed, ref } from 'vue';

const isProduction = import.meta.env.MODE === 'production';

export const useEnvStore = defineStore('envStore', () => {
    // States
    const _appVersion = ref(import.meta.env.VITE_APP_VERSION || (isProduction ? '/__ENV_APP_VERSION__PLACEHOLDER__/' : ''));

    const _i18nLocale = ref(import.meta.env.VITE_APP_I18N_LOCALE || (isProduction ? '/__ENV_I18N_LOCALE__PLACEHOLDER__/' : ''));
    const _i18nLocaleFallback = ref(import.meta.env.VITE_APP_I18N_LOCALE_FALLBACK || (isProduction ? '/__ENV_I18N_LOCALE_FALLBACK__PLACEHOLDER__/' : ''));

    const _notificationServiceUrl = ref(import.meta.env.VITE_APP_NOTIFICATION_SERVICE_URL || (isProduction ? '/__ENV_NOTIFICATION_SERVICE_URL__PLACEHOLDER__/' : ''));
    const _platformManagementUrl = ref(import.meta.env.VITE_APP_PLATFORM_MANAGEMENT_URL || (isProduction ? '/__ENV_PLATFORM_MANAGEMENT_URL__PLACEHOLDER__/' : ''));
    const _resourceManagementUrl = ref(import.meta.env.VITE_APP_RESOURCE_MANAGEMENT_URL || (isProduction ? '/__ENV_RESOURCE_MANAGEMENT_URL__PLACEHOLDER__/' : ''));
    const _serviceManagementUrl = ref(import.meta.env.VITE_APP_SERVICE_MANAGEMENT_URL || (isProduction ? '/__ENV_SERVICE_MANAGEMENT_URL__PLACEHOLDER__/' : ''));
    const _ansibleServiceUrl = ref(import.meta.env.VITE_APP_ANSIBLE_SERVICE_URL || (isProduction ? '/__ENV_ANSIBLE_SERVICE_URL__PLACEHOLDER__/' : ''));

    const _keycloakUrl = ref(import.meta.env.VITE_APP_KEYCLOAK_URL || (isProduction ? '/__ENV_KEYCLOAK_URL__PLACEHOLDER__/' : ''));
    const _keycloakRealm = ref(import.meta.env.VITE_APP_KEYCLOAK_REALM || (isProduction ? '/__ENV_KEYCLOAK_REALM__PLACEHOLDER__/' : ''));
    const _keycloakClientId = ref(import.meta.env.VITE_APP_KEYCLOAK_CLIENT_ID || (isProduction ? '/__ENV_KEYCLOAK_CLIENT_ID__PLACEHOLDER__/' : ''));


    const _basyxAasGuiUrl = ref(import.meta.env.VITE_APP_BASYX_AAS_GUI_URL || (isProduction ? '/__ENV_BASYX_AAS_GUI_URL__PLACEHOLDER__/' : ''));
    // Documentation of this version (docs image, served by the installation below /docs/); empty hides the links
    const _docsUrl = ref(import.meta.env.VITE_APP_DOCS_URL || (isProduction ? '/__ENV_DOCS_URL__PLACEHOLDER__/' : 'https://eclipse-slm.github.io/slm/'));

    // Getters
    const appVersion = computed(() => _appVersion.value);

    const i18nLocale = computed(() => _i18nLocale.value);
    const i18nLocaleFallback = computed(() => _i18nLocaleFallback.value);

    const notificationServiceUrl = computed(() => _notificationServiceUrl.value);
    const platformManagementUrl = computed(() => _platformManagementUrl.value);
    const resourceManagementUrl = computed(() => _resourceManagementUrl.value);
    const serviceManagementUrl = computed(() => _serviceManagementUrl.value);
    const ansibleServiceUrl = computed(() => _ansibleServiceUrl.value);

    const keycloakUrl = computed(() => _keycloakUrl.value);
    const keycloakRealm = computed(() => _keycloakRealm.value);
    const keycloakClientId = computed(() => _keycloakClientId.value);


    const basyxAasGuiUrl = computed(() => _basyxAasGuiUrl.value);
    const docsUrl = computed(() => _docsUrl.value);

    return {
        appVersion,
        i18nLocale,
        i18nLocaleFallback,
        notificationServiceUrl,
        platformManagementUrl,
        resourceManagementUrl,
        serviceManagementUrl,
        ansibleServiceUrl,
        keycloakUrl,
        keycloakRealm,
        keycloakClientId,
        basyxAasGuiUrl,
        docsUrl,
    };
});