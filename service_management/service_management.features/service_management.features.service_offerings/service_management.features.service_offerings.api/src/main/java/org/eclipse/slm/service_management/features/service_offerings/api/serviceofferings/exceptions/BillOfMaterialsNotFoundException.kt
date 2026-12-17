package org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.exceptions

import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.ResponseStatus
import java.util.UUID

@ResponseStatus(value = HttpStatus.NOT_FOUND)
class BillOfMaterialsNotFoundException(serviceOfferingVersionId: UUID) :
    RuntimeException("Service offering version '$serviceOfferingVersionId' has no bill of materials")
