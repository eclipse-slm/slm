import {defineStore} from "pinia";
import ServiceManagementClient from "@/api/service-management/service-management-client";
import type {ChangeControlSettings, MyPermissions, RiskClass} from "@/api/service-management/client";

interface ChangeManagementStoreState {
    loaded: boolean,
    permissions: MyPermissions | null,
    riskClasses: RiskClass[],
    settings: ChangeControlSettings | null,
}

/**
 * What the change request views need besides the requests themselves: the permissions of the current user, the
 * risk classes (names; the rules only for admins, operators and approvers) and the global settings (only for them). Not persisted: permissions must come from the server.
 */
export const useChangeManagementStore = defineStore('changeManagementStore', {
    state: (): ChangeManagementStoreState => ({
        loaded: false,
        permissions: null,
        riskClasses: [],
        settings: null,
    }),

    actions: {
        async load(force = false) {
            if (this.loaded && !force) {
                return;
            }
            const api = ServiceManagementClient.changeRequestsApi;
            const [permissions, riskClasses, settings] = await Promise.all([
                api.getMyPermissions(),
                api.getRiskClasses(),
                // only admins, operators and approvers may read the settings (403 for others): then without them
                api.getSettings().then(response => response.data, () => null),
            ]);
            this.permissions = permissions.data;
            this.riskClasses = [...(riskClasses.data ?? [])].sort((a, b) => (a.level ?? 0) - (b.level ?? 0));
            this.settings = settings;
            this.loaded = true;
        },

        async saveSettings(settings: ChangeControlSettings) {
            this.settings = (await ServiceManagementClient.changeRequestsApi.putSettings(settings)).data;
        },

        async saveRiskClass(riskClass: RiskClass) {
            // approverRoles/approverGroups are typed as Set (uniqueItems in the spec), but a Set serialises to {}:
            // send arrays
            const body = {
                ...riskClass,
                approverRoles: [...(riskClass.approverRoles ?? [])],
                approverGroups: [...(riskClass.approverGroups ?? [])],
            } as unknown as RiskClass;
            await ServiceManagementClient.changeRequestsApi.putRiskClass(riskClass.level!, body);
            await this.load(true);
        },

        async deleteRiskClass(level: number) {
            await ServiceManagementClient.changeRequestsApi.deleteRiskClass(level);
            await this.load(true);
        },
    },
});
