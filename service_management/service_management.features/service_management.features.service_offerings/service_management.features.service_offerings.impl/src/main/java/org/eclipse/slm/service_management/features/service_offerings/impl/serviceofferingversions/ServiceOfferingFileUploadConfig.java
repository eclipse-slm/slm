package org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferingversions;

import jakarta.servlet.MultipartConfigElement;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.util.unit.DataSize;

/**
 * Lets the servlet container accept files of service offering versions up to the documented limit. Without it the
 * default of Spring Boot applies (1 MB per file) and larger archives are answered with HTTP 413.
 * The bean replaces the one of Spring Boot, so {@code spring.servlet.multipart.*} has no effect in this service.
 */
@Configuration
public class ServiceOfferingFileUploadConfig {

    /** Boundaries and headers of the multipart request around the file. */
    private static final long REQUEST_OVERHEAD = 1024 * 1024;

    @Bean
    public MultipartConfigElement multipartConfigElement(
            @Value("${slm.service-management.file-archive.max-size:200MB}") DataSize maxFileSize) {
        return new MultipartConfigElement("", maxFileSize.toBytes(), maxFileSize.toBytes() + REQUEST_OVERHEAD, 0);
    }
}
