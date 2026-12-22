package org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances

import io.swagger.v3.oas.annotations.media.Schema

/** A subject and what it may do with a service instance. */
data class ServiceInstanceAccessGrant(
    @field:Schema(description = "Access policy subject: a group path (e.g. /userGroups/team-a) or a personal subject /users/<id>")
    val subject: String,
    val accessLevel: ServiceInstanceAccessLevel,
    @field:Schema(description = "GROUP for group paths, CLIENT for service accounts of clients, USER otherwise")
    val subjectType: ServiceInstanceAccessSubjectType,
    @field:Schema(description = "User name, client id or group path, if it could be resolved", nullable = true)
    val displayName: String? = null
)
