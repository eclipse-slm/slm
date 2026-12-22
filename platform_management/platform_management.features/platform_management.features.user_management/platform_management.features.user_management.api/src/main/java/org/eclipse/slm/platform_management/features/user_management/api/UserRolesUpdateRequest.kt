package org.eclipse.slm.platform_management.features.user_management.api

import com.fasterxml.jackson.annotation.JsonProperty

/** The assignable realm roles the user has afterwards; assignable roles that are not listed are revoked. */
data class UserRolesUpdateRequest(

    @param:JsonProperty(value = "roles", required = true)
    val roles: Set<String>,
)
