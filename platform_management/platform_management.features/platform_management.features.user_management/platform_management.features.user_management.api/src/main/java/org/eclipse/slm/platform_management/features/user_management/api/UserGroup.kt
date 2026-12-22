package org.eclipse.slm.platform_management.features.user_management.api

import com.fasterxml.jackson.annotation.JsonProperty

/** Shared user group below /userGroups with the user names of its members (service accounts of agents included). */
data class UserGroup(
    @param:JsonProperty("name")
    val name: String,

    /** Full path, used as owner group (fullPathOwnerGroupId) of objects, e.g. /userGroups/team-a */
    @param:JsonProperty("path")
    val path: String,

    @param:JsonProperty("description")
    val description: String?,

    @param:JsonProperty("members")
    val members: List<String>,
)
