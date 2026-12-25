package org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.exceptions

import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.ResponseStatus

/** A request contains the mask of a secret value, but there is no stored value it could stand for. */
@ResponseStatus(value = HttpStatus.BAD_REQUEST)
class MaskedSecretWithoutValueException(name: String)
    : RuntimeException("'$name' is masked and has no stored value: enter the value")
