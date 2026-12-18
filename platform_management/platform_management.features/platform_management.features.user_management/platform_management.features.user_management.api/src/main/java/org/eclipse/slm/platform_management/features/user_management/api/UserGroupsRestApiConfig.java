package org.eclipse.slm.platform_management.features.user_management.api;

public class UserGroupsRestApiConfig {

    public static final String BASE_PATH = "/user-groups";

    public static final String TAG = "User Groups";

    /** Keycloak parent group of the shared user groups: the full path of a group is /userGroups/<name>. */
    public static final String PARENT_GROUP = "userGroups";
}
