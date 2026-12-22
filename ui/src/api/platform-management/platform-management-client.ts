import axios from "axios";
import {
     CredentialManagementApi,
     type UserCreateRequest,
} from "@/api/platform-management/client";

export interface UserOverviewResponse {
    username: string;
    firstName: string;
    lastName: string;
    email: string;
    admin: boolean;
    /** Assignable realm roles of the user */
    roles: string[];
}

export interface UserGroup {
    name: string;
    /** Full path, used as owner group of objects, e.g. /userGroups/team-a */
    path: string;
    description?: string;
    members: string[];
}

export interface UserGroupCreateRequest {
    name: string;
    description?: string;
}

class PlatformManagementClient{

    apiUrl = "/platform-management";

    credentialsApi = new CredentialManagementApi(undefined, this.apiUrl);

    async getUsers(): Promise<UserOverviewResponse[]> {
        return axios
            .get<UserOverviewResponse[]>(`${this.apiUrl}/users`)
            .then(response => response.data);
    }

    async createUser(userCreateRequest: UserCreateRequest): Promise<void> {
        return axios
            .post(`${this.apiUrl}/users`, userCreateRequest)
            .then(() => undefined);
    }

    async makeUserAdmin(username: string): Promise<void> {
        return axios
            .post(`${this.apiUrl}/users/${encodeURIComponent(username)}/admin`)
            .then(() => undefined);
    }

    async getAssignableRoles(): Promise<string[]> {
        return axios
            .get<string[]>(`${this.apiUrl}/users/assignable-roles`)
            .then(response => response.data);
    }

    /** Assigns the roles and revokes all other assignable roles of the user. */
    async setUserRoles(username: string, roles: string[]): Promise<string[]> {
        return axios
            .put<string[]>(`${this.apiUrl}/users/${encodeURIComponent(username)}/roles`, { roles })
            .then(response => response.data);
    }

    async getUserGroups(): Promise<UserGroup[]> {
        return axios
            .get<UserGroup[]>(`${this.apiUrl}/user-groups`)
            .then(response => response.data);
    }

    async createUserGroup(request: UserGroupCreateRequest): Promise<UserGroup> {
        return axios
            .post<UserGroup>(`${this.apiUrl}/user-groups`, request)
            .then(response => response.data);
    }

    async deleteUserGroup(name: string): Promise<void> {
        return axios
            .delete(`${this.apiUrl}/user-groups/${encodeURIComponent(name)}`)
            .then(() => undefined);
    }

    async addUserGroupMember(name: string, username: string): Promise<void> {
        return axios
            .put(`${this.apiUrl}/user-groups/${encodeURIComponent(name)}/members/${encodeURIComponent(username)}`)
            .then(() => undefined);
    }

    async removeUserGroupMember(name: string, username: string): Promise<void> {
        return axios
            .delete(`${this.apiUrl}/user-groups/${encodeURIComponent(name)}/members/${encodeURIComponent(username)}`)
            .then(() => undefined);
    }

    async deleteUser(username: string): Promise<void> {
        return axios
            .delete(`${this.apiUrl}/users/${encodeURIComponent(username)}`)
            .then(() => undefined);
    }
}

export default new PlatformManagementClient()