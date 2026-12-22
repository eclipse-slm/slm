import ApiState from '@/api/apiState'
import {defineStore} from "pinia";
import ResourceManagementClient from "@/api/resource-management/resource-management-client";
import type {ProductionWindowState, ProductionWindowAssignment, ProductionWindowProfile} from "@/api/resource-management/client";

/** Window state of a resource; null: the resource has no production window. */
export type WindowState = ProductionWindowState | null;

interface ProductionWindowsStoreState {
    apiState: number,
    profiles: ProductionWindowProfile[],
    assignments: ProductionWindowAssignment[],
    states: Record<string, WindowState | undefined>,
}

/** Production window profiles and their assignment to resources (admin page). */
export const useProductionWindowsStore = defineStore('productionWindowsStore', {
    state: (): ProductionWindowsStoreState => ({
        apiState: ApiState.INIT,
        profiles: [],
        assignments: [],
        states: {},
    }),

    getters: {
        profileById: (state) => (id?: string | null) => state.profiles.find(profile => profile.id === id),
        assignmentOf: (state) => (resourceId?: string | null) =>
            state.assignments.find(assignment => assignment.resourceId === resourceId),
    },

    actions: {
        async getProfiles() {
            const response = await ResourceManagementClient.productionWindowsApi.getProfiles();
            this.profiles = [...(response.data ?? [])]
                .sort((a, b) => (a.name ?? '').localeCompare(b.name ?? ''));
        },

        async getAssignments() {
            const response = await ResourceManagementClient.productionWindowsApi.getAssignments();
            this.assignments = response.data ?? [];
        },

        async createProfile(body: ProductionWindowProfile) {
            await ResourceManagementClient.productionWindowsApi.createProfile(body);
            await this.reloadAfterChange();
        },

        async updateProfile(profileId: string, body: ProductionWindowProfile) {
            await ResourceManagementClient.productionWindowsApi.updateProfile(profileId, body);
            await this.reloadAfterChange();
        },

        async deleteProfile(profileId: string) {
            await ResourceManagementClient.productionWindowsApi.deleteProfile(profileId);
            await this.reloadAfterChange();
            // A successful delete is authoritative even if the list reload failed.
            this.profiles = this.profiles.filter(profile => profile.id !== profileId);
        },

        async assign(resourceIds: string[], profileId: string) {
            await ResourceManagementClient.productionWindowsApi.setAssignments(
                resourceIds.map(resourceId => ({resourceId, profileId})));
            await this.reloadAfterChange();
            await Promise.all(resourceIds.map(resourceId => this.getState(resourceId)));
        },

        async unassign(resourceId: string) {
            await ResourceManagementClient.productionWindowsApi.deleteAssignment(resourceId);
            this.assignments = this.assignments.filter(assignment => assignment.resourceId !== resourceId);
            delete this.states[resourceId];
        },

        /** Window state of one resource; errors leave the state unknown. */
        async getState(resourceId: string) {
            try {
                const response = await ResourceManagementClient.productionWindowsApi.getProductionWindowState(resourceId);
                // without a profile the resource has no window
                this.states[resourceId] = response.data.profileId ? response.data : null;
            } catch (e) {
                delete this.states[resourceId];
                console.error(`Failed to get the production window state of resource '${resourceId}'`, e);
            }
        },

        async getStates() {
            await Promise.all(this.assignments
                .map(assignment => assignment.resourceId)
                .filter((resourceId): resourceId is string => !!resourceId)
                .map(resourceId => this.getState(resourceId)));
        },

        // The change already succeeded; a failed reload must not make it look failed.
        async reloadAfterChange() {
            try {
                await Promise.all([this.getProfiles(), this.getAssignments()]);
            } catch (e) {
                console.error('Failed to reload production windows after a successful change', e);
            }
        },

        async updateStore() {
            this.apiState = this.apiState === ApiState.INIT ? ApiState.LOADING : ApiState.UPDATING;
            try {
                await Promise.all([this.getProfiles(), this.getAssignments()]);
                this.apiState = ApiState.LOADED;
            } catch (e) {
                this.apiState = ApiState.ERROR;
                console.log("Failed to update productionWindowsStore: ", e);
                return;
            }
            await this.getStates();
        },
    },
});
