package org.eclipse.slm.platform_management.features.user_management.impl

import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.ResponseStatus

/** The roles cannot be assigned: unknown, managed by the SLM itself, or not allowed together. */
@ResponseStatus(HttpStatus.BAD_REQUEST)
class InvalidUserRolesException(message: String) : RuntimeException(message)
