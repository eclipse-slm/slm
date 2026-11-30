package org.eclipse.slm.ansible_service.service.client;

import feign.Client;
import feign.Feign;
import feign.Request;
import feign.RequestTemplate;
import feign.RetryableException;
import feign.Retryer;
import org.eclipse.slm.ansible_service.api.model.AnsibleJobCreateRequest;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.http.HttpMessageConverters;
import org.springframework.cloud.openfeign.support.ResponseEntityDecoder;
import org.springframework.cloud.openfeign.support.SpringDecoder;
import org.springframework.cloud.openfeign.support.SpringEncoder;
import org.springframework.cloud.openfeign.support.SpringMvcContract;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;

import java.io.IOException;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ServiceAuthorizationRequestInterceptorTest {

    private static final String HEADER = "X-Slm-Service-Authorization";

    @Test
    void addsUserAndServiceAuthorization() {
        var template = new RequestTemplate();
        new ServiceAuthorizationRequestInterceptor("user-jwt", () -> "svc-jwt").apply(template);

        assertThat(template.headers().get("Authorization")).containsExactly("Bearer user-jwt");
        assertThat(template.headers().get(HEADER)).containsExactly("Bearer svc-jwt");
    }

    @Test
    void keepsExistingBearerPrefix() {
        var template = new RequestTemplate();
        new ServiceAuthorizationRequestInterceptor("user-jwt", () -> "bearer svc-jwt").apply(template);

        assertThat(template.headers().get(HEADER)).containsExactly("bearer svc-jwt");
    }

    @Test
    void explicitHeaderWinsAndSupplierIsNotCalled() {
        var calls = new AtomicInteger();
        var template = new RequestTemplate();
        template.header(HEADER, "Bearer explicit");
        new ServiceAuthorizationRequestInterceptor("user-jwt", () -> {
            calls.incrementAndGet();
            return "svc-jwt";
        }).apply(template);

        assertThat(template.headers().get(HEADER)).containsExactly("Bearer explicit");
        assertThat(calls).hasValue(0);
    }

    @Test
    void supplierIsCalledPerRequest() {
        var calls = new AtomicInteger();
        var interceptor = new ServiceAuthorizationRequestInterceptor("user-jwt", () -> "svc-" + calls.incrementAndGet());
        var first = new RequestTemplate();
        var second = new RequestTemplate();
        interceptor.apply(first);
        interceptor.apply(second);

        assertThat(first.headers().get(HEADER)).containsExactly("Bearer svc-1");
        assertThat(second.headers().get(HEADER)).containsExactly("Bearer svc-2");
    }

    @Test
    void missingServiceTokenFails() {
        var interceptor = new ServiceAuthorizationRequestInterceptor("user-jwt", () -> " ");
        assertThatThrownBy(() -> interceptor.apply(new RequestTemplate()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageNotContaining("user-jwt");
    }

    /** createJob with a null header argument sends the header exactly once (from the interceptor). */
    @Test
    void createJobWithoutExplicitHeaderSendsInterceptorHeaderOnce() {
        var request = captureCreateJob(null);
        assertThat(request.headers().get(HEADER)).containsExactly("Bearer svc-jwt");
        assertThat(request.headers().get("Authorization")).containsExactly("Bearer user-jwt");
        assertThat(request.httpMethod()).isEqualTo(Request.HttpMethod.POST);
        assertThat(request.url()).isEqualTo("http://ansible/ansible-service/jobs");
    }

    @Test
    void createJobWithExplicitHeaderSendsOnlyExplicitValue() {
        var request = captureCreateJob("Bearer explicit");
        assertThat(request.headers().get(HEADER)).containsExactly("Bearer explicit");
    }

    private static Request captureCreateJob(String explicitHeader) {
        var captured = new AtomicReference<Request>();
        Client client = (request, options) -> {
            captured.set(request);
            throw new IOException("captured");
        };
        HttpMessageConverters converters = new HttpMessageConverters(false, List.of(new MappingJackson2HttpMessageConverter()));
        var api = Feign.builder()
                .contract(new SpringMvcContract())
                .encoder(new SpringEncoder(() -> converters))
                .decoder(new ResponseEntityDecoder(new SpringDecoder(() -> converters)))
                .retryer(Retryer.NEVER_RETRY)
                .client(client)
                .requestInterceptor(new ServiceAuthorizationRequestInterceptor("user-jwt", () -> "svc-jwt"))
                .target(AnsibleJobsApiClient.class, "http://ansible/ansible-service/jobs");

        assertThatThrownBy(() -> api.createJob(explicitHeader, new AnsibleJobCreateRequest(null, null, null, null, null, null)))
                .isInstanceOf(RetryableException.class);
        return captured.get();
    }
}
