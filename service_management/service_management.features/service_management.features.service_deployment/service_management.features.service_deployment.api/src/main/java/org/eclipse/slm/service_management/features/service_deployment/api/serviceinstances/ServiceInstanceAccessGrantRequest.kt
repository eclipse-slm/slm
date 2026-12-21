package org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances

import io.swagger.v3.oas.annotations.media.Schema

/** Gives a subject a level on a service instance (replaces the level it had through its own grant). */
data class ServiceInstanceAccessGrantRequest(
    val subjectType: ServiceInstanceAccessSubjectType,
    @field:Schema(description = "USER: user id or user name; CLIENT: client id (with service account); GROUP: full group path")
    val subject: String,
    val accessLevel: ServiceInstanceAccessLevel
)
