package org.eclipse.slm.resource_management.common.remote_access

import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.ResponseStatus
import java.util.*

/** The credential of a remote access to create does not exist or the user has no access to it. */
@ResponseStatus(value = HttpStatus.BAD_REQUEST)
class RemoteAccessCredentialInvalidException(credentialId: UUID?, cause: Throwable?) :
    RuntimeException("Credential '$credentialId' of the remote access does not exist or is not accessible", cause)
