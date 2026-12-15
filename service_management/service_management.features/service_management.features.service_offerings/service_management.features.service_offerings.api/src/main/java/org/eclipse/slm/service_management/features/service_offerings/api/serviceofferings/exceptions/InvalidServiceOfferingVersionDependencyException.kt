package org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.exceptions

import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.ResponseStatus

/** A dependency of a service offering version is not valid (no or unknown service offering, own offering, invalid version range, cycle) */
@ResponseStatus(value = HttpStatus.BAD_REQUEST)
class InvalidServiceOfferingVersionDependencyException(message: String?) : RuntimeException(message)
