package org.eclipse.slm.service_management.features.service_offerings.api.servicevendors.exceptions;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

@ResponseStatus(value = HttpStatus.FORBIDDEN)
public class ServiceVendorAccessDenied extends RuntimeException {

    public ServiceVendorAccessDenied(String message)
    {
        super(message);
    }

}

