package org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.exceptions

import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.ResponseStatus

/** The bill of materials of a service offering version is larger than allowed (`service-management.bill-of-materials.max-size`) */
@ResponseStatus(value = HttpStatus.PAYLOAD_TOO_LARGE)
class BillOfMaterialsTooLargeException(sizeInBytes: Long, maxSizeInBytes: Long) :
    InvalidBillOfMaterialsException("Bill of materials has $sizeInBytes bytes, at most $maxSizeInBytes bytes are allowed")
