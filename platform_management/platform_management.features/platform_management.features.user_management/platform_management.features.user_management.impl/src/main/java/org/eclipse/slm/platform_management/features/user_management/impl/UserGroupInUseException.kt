package org.eclipse.slm.platform_management.features.user_management.impl

import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.ResponseStatus

/** The group still owns objects: deleting it would let a new group with the same path inherit the access. */
@ResponseStatus(HttpStatus.CONFLICT)
class UserGroupInUseException(message: String) : RuntimeException(message)
