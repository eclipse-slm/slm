package org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferingversions;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.ServiceOfferingVersionsRestApiConfig;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.util.unit.DataSize;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.regex.Pattern;

/**
 * Rejects too large bodies of the requests that can carry a bill of materials before they are read into memory:
 * {@code PUT .../versions/{id}/bill-of-materials} (limit: {@code service-management.bill-of-materials.max-size}) and
 * create/update of a version (the bill of materials is a JSON string in the body, so the limit is twice the maximum
 * plus 1 MiB for escaping and the rest of the version).
 *
 * <p>A request whose {@code Content-Length} is above the limit is answered with HTTP 413 without reading the body;
 * for a body of unknown length (chunked) the stream stops at the limit with an {@link IOException}. The exact size
 * of the bill of materials is checked afterwards by the handler.
 */
@Component
public class RequestBodyLimitFilter extends OncePerRequestFilter {

    private static final String BASE = Pattern.quote(ServiceOfferingVersionsRestApiConfig.BASE_PATH);
    private static final Pattern BOM_PATH = Pattern.compile("^" + BASE + "/[^/]+/versions/[^/]+/bill-of-materials/?$");
    private static final Pattern VERSION_PATH = Pattern.compile("^" + BASE + "/[^/]+/versions(/[^/]+)?/?$");
    private static final long VERSION_OVERHEAD = 1024 * 1024;

    private final long billOfMaterialsMaxSize;

    public RequestBodyLimitFilter(
            @Value("${service-management.bill-of-materials.max-size:5MB}") String billOfMaterialsMaxSize) {
        this.billOfMaterialsMaxSize = DataSize.parse(billOfMaterialsMaxSize).toBytes();
    }

    /** The largest body accepted for the request, -1 if it is not limited by this filter. */
    long limitOf(String method, String path) {
        if (!"PUT".equals(method) && !"POST".equals(method)) {
            return -1;
        }
        if ("PUT".equals(method) && BOM_PATH.matcher(path).matches()) {
            return this.billOfMaterialsMaxSize;
        }
        if (VERSION_PATH.matcher(path).matches()) {
            return 2 * this.billOfMaterialsMaxSize + VERSION_OVERHEAD;
        }
        return -1;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        var limit = this.limitOf(request.getMethod(), request.getRequestURI().substring(request.getContextPath().length()));
        if (limit < 0) {
            chain.doFilter(request, response);
            return;
        }
        if (request.getContentLengthLong() > limit) {
            response.sendError(HttpServletResponse.SC_REQUEST_ENTITY_TOO_LARGE,
                    "Request body larger than " + limit + " bytes");
            return;
        }
        chain.doFilter(new LimitedRequest(request, limit), response);
    }

    private static class LimitedRequest extends HttpServletRequestWrapper {
        private final long limit;

        LimitedRequest(HttpServletRequest request, long limit) {
            super(request);
            this.limit = limit;
        }

        @Override
        public ServletInputStream getInputStream() throws IOException {
            return new LimitedStream(super.getInputStream(), this.limit);
        }
    }

    private static class LimitedStream extends ServletInputStream {
        private final ServletInputStream delegate;
        private final long limit;
        private long count;

        LimitedStream(ServletInputStream delegate, long limit) {
            this.delegate = delegate;
            this.limit = limit;
        }

        private void add(long n) throws IOException {
            if (n > 0) {
                this.count += n;
                if (this.count > this.limit) {
                    throw new IOException("Request body larger than " + this.limit + " bytes");
                }
            }
        }

        @Override
        public int read() throws IOException {
            var b = this.delegate.read();
            if (b >= 0) {
                this.add(1);
            }
            return b;
        }

        @Override
        public int read(byte[] buffer, int off, int len) throws IOException {
            var n = this.delegate.read(buffer, off, len);
            this.add(n);
            return n;
        }

        @Override
        public boolean isFinished() {
            return this.delegate.isFinished();
        }

        @Override
        public boolean isReady() {
            return this.delegate.isReady();
        }

        @Override
        public void setReadListener(ReadListener readListener) {
            this.delegate.setReadListener(readListener);
        }
    }
}
