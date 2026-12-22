package org.eclipse.slm.platform_management.features.user_management.impl

import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.ResponseStatus

/** The user still owns devices, clusters or service instances: nobody could use or remove them without the user. */
@ResponseStatus(HttpStatus.CONFLICT)
class UserInUseException(message: String) : RuntimeException(message)
