package org.eclipse.slm.service_management.features.service_deployment.impl.auditevents;

import org.eclipse.slm.service_management.features.service_deployment.api.auditevents.DeviceAuditEventBatchTooLargeException;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpInputMessage;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.RequestBodyAdviceAdapter;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Type;

/**
 * Limits the body of a request that reports device audit events ({@code service-management.audit-events.max-request-bytes})
 * before it is parsed: refused by its Content-Length, or after reading at most one byte more than allowed if the length
 * is not declared (chunked). Answered with HTTP 413 by {@link DeviceAuditEventsRestController}.
 */
@ControllerAdvice(assignableTypes = DeviceAuditEventsRestController.class)
public class DeviceAuditEventBodyLimit extends RequestBodyAdviceAdapter {

    private final DeviceAuditEventProperties properties;

    public DeviceAuditEventBodyLimit(DeviceAuditEventProperties properties) {
        this.properties = properties;
    }

    @Override
    public boolean supports(MethodParameter methodParameter, Type targetType,
                            Class<? extends HttpMessageConverter<?>> converterType) {
        return true;
    }

    @Override
    public HttpInputMessage beforeBodyRead(HttpInputMessage inputMessage, MethodParameter parameter, Type targetType,
                                           Class<? extends HttpMessageConverter<?>> converterType) throws IOException {
        var limit = this.properties.getMaxRequestBytes();
        if (inputMessage.getHeaders().getContentLength() > limit) {
            throw tooLarge(limit);
        }
        var body = inputMessage.getBody().readNBytes(limit + 1);
        if (body.length > limit) {
            throw tooLarge(limit);
        }
        return new BufferedInputMessage(inputMessage.getHeaders(), body);
    }

    private static DeviceAuditEventBatchTooLargeException tooLarge(int limit) {
        return new DeviceAuditEventBatchTooLargeException("Request body is larger than the allowed " + limit
                + " bytes; split the batch");
    }

    private record BufferedInputMessage(HttpHeaders headers, byte[] body) implements HttpInputMessage {

        @Override
        public HttpHeaders getHeaders() {
            return this.headers;
        }

        @Override
        public InputStream getBody() {
            return new ByteArrayInputStream(this.body);
        }
    }
}
