package org.eclipse.slm.platform_management.features.user_management.api

import com.fasterxml.jackson.annotation.JsonProperty
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Pattern
import jakarta.validation.constraints.Size

/** Shared user group (team) below /userGroups that can own objects (resources, credentials, service instances). */
data class UserGroupCreateRequest(

    @field:NotBlank(message = "Group name must not be blank")
    @field:Pattern(
        regexp = UserGroupCreateRequest.NAME_PATTERN,
        message = "Group name must start with a lower case letter or digit and contain only lower case letters, digits and '-' (at most 63 characters)",
    )
    @param:JsonProperty("name")
    val name: String,

    @field:Size(max = 255, message = "Description must not be longer than 255 characters")
    @param:JsonProperty("description")
    val description: String? = null,
) {
    companion object {
        const val NAME_PATTERN = "^[a-z0-9][a-z0-9-]{0,62}$"
    }
}
