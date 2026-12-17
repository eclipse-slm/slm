import ApiState from '@/api/apiState'
import {defineStore} from "pinia";
import ServiceManagementClient from "@/api/service-management/service-management-client";
import type {Evaluation, JobGateAssignment, JobGateProfile} from "@/api/service-management/client";

/** Window state of a resource; null: the resource has no production window (404). */
export type WindowState = Evaluation | null;

interface ProductionWindowsStoreState {
    apiState: number,
    profiles: JobGateProfile[],
    assignments: JobGateAssignment[],
    states: Record<string, WindowState | undefined>,
}

function statusOf(e: unknown): number | undefined {
    return (e as { response?: { status?: number } })?.response?.status;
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
            const response = await ServiceManagementClient.productionWindowsApi.getProfiles();
            this.profiles = [...(response.data ?? [])]
                .sort((a, b) => (a.name ?? '').localeCompare(b.name ?? ''));
        },

        async getAssignments() {
            const response = await ServiceManagementClient.productionWindowsApi.getAssignments();
            this.assignments = response.data ?? [];
        },

        async createProfile(body: JobGateProfile) {
            await ServiceManagementClient.productionWindowsApi.createProfile(body);
            await this.reloadAfterChange();
        },

        async updateProfile(profileId: string, body: JobGateProfile) {
            await ServiceManagementClient.productionWindowsApi.updateProfile(profileId, body);
            await this.reloadAfterChange();
        },

        async deleteProfile(profileId: string) {
            await ServiceManagementClient.productionWindowsApi.deleteProfile(profileId);
            await this.reloadAfterChange();
            // A successful delete is authoritative even if the list reload failed.
            this.profiles = this.profiles.filter(profile => profile.id !== profileId);
        },

        async assign(resourceIds: string[], profileId: string) {
            await ServiceManagementClient.productionWindowsApi.setAssignments(
                resourceIds.map(resourceId => ({resourceId, profileId})));
            await this.reloadAfterChange();
            await Promise.all(resourceIds.map(resourceId => this.getState(resourceId)));
        },

        async unassign(resourceId: string) {
            await ServiceManagementClient.productionWindowsApi.deleteAssignment(resourceId);
            this.assignments = this.assignments.filter(assignment => assignment.resourceId !== resourceId);
            delete this.states[resourceId];
        },

        /** Window state of one resource; 404 means "no window", other errors leave the state unknown. */
        async getState(resourceId: string) {
            try {
                const response = await ServiceManagementClient.productionWindowsApi.getState(resourceId);
                this.states[resourceId] = response.data;
            } catch (e) {
                if (statusOf(e) === 404) {
                    this.states[resourceId] = null;
                } else {
                    delete this.states[resourceId];
                    console.error(`Failed to get the production window state of resource '${resourceId}'`, e);
                }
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
