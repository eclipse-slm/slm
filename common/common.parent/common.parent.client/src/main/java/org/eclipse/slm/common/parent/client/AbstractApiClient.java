package org.eclipse.slm.common.parent.client;

import feign.Feign;
import feign.Logger;
import feign.Request;
import feign.Retryer;
import feign.slf4j.Slf4jLogger;
import org.eclipse.slm.common.restclient.feign.ResponseErrorDecoder;
import org.eclipse.slm.common.restclient.feign.auth.AuthRequestInterceptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.cloud.openfeign.support.FeignHttpMessageConverters;
import org.springframework.cloud.openfeign.support.ResponseEntityDecoder;
import org.springframework.cloud.openfeign.support.SpringDecoder;
import org.springframework.cloud.openfeign.support.SpringEncoder;
import org.springframework.cloud.openfeign.support.SpringMvcContract;

import org.slf4j.LoggerFactory;

import java.util.Objects;

public abstract class AbstractApiClient {

    private final static org.slf4j.Logger LOG = LoggerFactory.getLogger(AbstractApiClient.class);

    protected final String baseUrl;
    protected final ObjectProvider<FeignHttpMessageConverters> messageConverters;
    protected final AuthRequestInterceptor authRequestInterceptor;

    public AbstractApiClient(String baseUrl,
                             ObjectProvider<FeignHttpMessageConverters> messageConverters,
                             AuthRequestInterceptor authRequestInterceptor) {
        this.baseUrl= baseUrl;
        this.messageConverters = messageConverters;
        this.authRequestInterceptor = authRequestInterceptor;
    }

    protected  <T> T buildFeignClient(Class<T> feignClientClass, String baseUrl) {
        T client = builder(feignClientClass).target(feignClientClass, baseUrl);
        LOG.debug("Feign Client client for {} with base URL '{}' create", feignClientClass.getSimpleName(), baseUrl);
        return client;
    }

    /**
     * Like {@link #buildFeignClient(Class, String)}, but with explicit timeouts and retry behaviour instead of Feign's
     * defaults (connect 10 s, read 60 s, up to 5 attempts on I/O errors). Use {@link Retryer#NEVER_RETRY} for
     * non-idempotent requests: Feign's default retryer re-sends a request after an I/O error such as a read timeout,
     * i.e. also when the server may already have processed it.
     *
     * @param options timeouts of every request of the client
     * @param retryer retry behaviour on I/O errors
     */
    protected <T> T buildFeignClient(Class<T> feignClientClass, String baseUrl, Request.Options options,
                                     Retryer retryer) {
        T client = builder(feignClientClass)
                .options(Objects.requireNonNull(options, "options"))
                .retryer(Objects.requireNonNull(retryer, "retryer"))
                .target(feignClientClass, baseUrl);
        LOG.debug("Feign Client client for {} with base URL '{}' create (connect timeout {} ms, read timeout {} ms)",
                feignClientClass.getSimpleName(), baseUrl, options.connectTimeoutMillis(), options.readTimeoutMillis());
        return client;
    }

    private Feign.Builder builder(Class<?> feignClientClass) {
        return Feign.builder()
                .contract(new SpringMvcContract())
                .encoder(new SpringEncoder(messageConverters))
                .decoder(new ResponseEntityDecoder(new SpringDecoder(messageConverters)))
                .logger(new Slf4jLogger(feignClientClass))
                .logLevel(Logger.Level.FULL)
                .errorDecoder(new ResponseErrorDecoder())
                .requestInterceptor(authRequestInterceptor);
    }

}
