package org.eclipse.slm.platform_management.features.user_management.impl

import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.ResponseStatus

/** Administrators cannot revoke their own admin role, and at least one administrator must remain. */
@ResponseStatus(HttpStatus.CONFLICT)
class AdminRoleRevocationNotAllowedException(message: String) : RuntimeException(message)
