package org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.exceptions

import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.ResponseStatus

/** The bill of materials of a service offering version is no valid CycloneDX JSON document */
@ResponseStatus(value = HttpStatus.BAD_REQUEST)
open class InvalidBillOfMaterialsException(message: String?) : RuntimeException(message)
