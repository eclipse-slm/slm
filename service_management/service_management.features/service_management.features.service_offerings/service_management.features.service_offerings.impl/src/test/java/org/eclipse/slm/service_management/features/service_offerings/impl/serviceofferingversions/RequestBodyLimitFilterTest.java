package org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferingversions;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.io.IOException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RequestBodyLimitFilterTest {

    private static final String BOM = "/services/offerings/a/versions/b/bill-of-materials";
    private final RequestBodyLimitFilter filter = new RequestBodyLimitFilter("1KB");

    @Test
    void limitsOnlyTheEndpointsThatCarryABom() {
        assertThat(filter.limitOf("PUT", BOM)).isEqualTo(1024);
        assertThat(filter.limitOf("GET", BOM)).isEqualTo(-1);
        assertThat(filter.limitOf("POST", "/services/offerings/a/versions")).isEqualTo(2 * 1024 + 1024 * 1024);
        assertThat(filter.limitOf("PUT", "/services/offerings/a/versions/b")).isEqualTo(2 * 1024 + 1024 * 1024);
        assertThat(filter.limitOf("POST", "/services/offerings/a/versions/b/file")).isEqualTo(-1);
        assertThat(filter.limitOf("PUT", "/services/other")).isEqualTo(-1);
    }

    @Test
    void rejectsTooLargeContentLengthWithoutReadingTheBody() throws Exception {
        var request = new MockHttpServletRequest("PUT", BOM);
        request.setContent(new byte[2000]);
        var response = new MockHttpServletResponse();
        var chain = new MockFilterChain();
        filter.doFilter(request, response, chain);
        assertThat(response.getStatus()).isEqualTo(413);
        assertThat(chain.getRequest()).isNull();
    }

    @Test
    void stopsAChunkedBodyAtTheLimit() throws Exception {
        // unknown length: Content-Length -1
        var unknown = new MockHttpServletRequest("PUT", BOM) {
            @Override
            public long getContentLengthLong() {
                return -1;
            }
        };
        unknown.setContent(new byte[2000]);
        var chain = new MockFilterChain();
        filter.doFilter(unknown, new MockHttpServletResponse(), chain);
        var stream = chain.getRequest().getInputStream();
        assertThatThrownBy(stream::readAllBytes).isInstanceOf(IOException.class);
    }

    @Test
    void passesASmallBody() throws Exception {
        var request = new MockHttpServletRequest("PUT", BOM);
        request.setContent(new byte[100]);
        var chain = new MockFilterChain();
        filter.doFilter(request, new MockHttpServletResponse(), chain);
        assertThat(chain.getRequest().getInputStream().readAllBytes()).hasSize(100);
    }
}
