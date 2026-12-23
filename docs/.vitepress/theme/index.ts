import type { Theme } from 'vitepress';
// Without the default font (Inter); Geist is the font of the UI, bundled from the same packages
import DefaultTheme from 'vitepress/theme-without-fonts';
import '@fontsource-variable/geist';
import '@fontsource-variable/geist/wght-italic.css';
import '@fontsource-variable/geist-mono';
import { enhanceAppWithTabs } from 'vitepress-plugin-tabs/client';
import versions from '../components/versions.vue';
import Layout from "./Layout.vue";
import SlmLanding from './components/SlmLanding.vue';
import './custom.css';

export default <Theme>{
    extends: DefaultTheme,
    Layout,
    enhanceApp({ app }) {
        enhanceAppWithTabs(app);
        app.component('versions', versions);
        app.component('SlmLanding', SlmLanding);
        // https://vuejs.org/api/application.html#app-config-globalproperties
        app.config.globalProperties.$slm = {
            version: {
                full: '22.7.0'
            },
            ports: {
                platformManagement: '9001',
                notificationService: '9002',
                informationService: '9003',
                resourceManagement: '9010',
                serviceManagement: '9020',
                ansibleService: '9030',
                vault: '8200'
            },
            basePaths: {
                platformManagement: '/platform-management',
                notificationService: '/notification-service',
                informationService: '/information-service',
                resourceManagement: '/resource-management',
                serviceManagement: '/service-management',
                ansibleService: '/ansible-service'
            }
        };
        app.config.globalProperties.$consul = {
            version: {
                full: '2.1.1'
            },
            ports: {
                http: '8500'
            }
        };
        app.config.globalProperties.$keycloak = {
            version: {
                full: '26.8.2'
            },
            ports: {
                https: '443'
            }
        };
        app.config.globalProperties.$minio = {
            version: {
                full: 'RELEASE.2026-11-12T00-00-00Z'
            },
            ports: {
                console: '9091',
                api: '9000'
            }
        };
        app.config.globalProperties.$prometheus = {
            version: {
                full: 'v3.16.0'
            },
            ports: {
                http: '9090',
            }
        };
        app.config.globalProperties.$rabbitmq = {
            version: {
                full: '4.0.5-management-alpine'
            },
            ports: {
                http: '15672',
            }
        };
        app.config.globalProperties.$traefik = {
            version: {
                full: 'v3.8.0'
            },
            ports: {
                dashboard: '7071'
            }
        };
        app.config.globalProperties.$vault = {
            version: {
                full: '2.7.3'
            },
            ports: {
                http: '8200'
            }
        };
        app.config.globalProperties.$basyx = {
            version: {
                discovery: '2.0.0-milestone-17',
                shell_registry: '2.0.0-milestone-17',
                sm_registry: '2.0.0-milestone-17',
                env: '2.0.0-milestone-17',
                gui: 'v2-261113',
            },
            ports: {
                discovery: '8084',
                shell_registry: '8082',
                sm_registry: '8083',
                env: '8081',
                gui: '80',
            },
            basePaths: {
                discovery: '/aas/discovery',
                shell_registry: '/aas/shell-registry',
                sm_registry: '/aas/submodel-registry',
                env: '/aas/environment',
                gui: '/aas/ui',
            }
        };
    },
};
