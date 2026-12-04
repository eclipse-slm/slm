package org.eclipse.slm.common.restclient.feign;

import tools.jackson.module.kotlin.KotlinFeature;
import tools.jackson.module.kotlin.KotlinModule;
import feign.codec.ErrorDecoder;
import feign.jackson3.Jackson3Decoder;
import feign.jackson3.Jackson3Encoder;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;
import org.eclipse.slm.common.restclient.feign.auth.AuthRequestInterceptor;


public class FeignClientFactory {

    public static <T> T createClient(Class<T> clientClass, String baseUrl) {
        return createClient(clientClass, baseUrl, null);
    }

    public static <T> T createClient(Class<T> clientClass, String baseUrl, AuthRequestInterceptor authRequestInterceptor) {
        return createClient(clientClass, baseUrl, authRequestInterceptor, null);
    }

    public static <T> T createClient(Class<T> clientClass, String baseUrl, AuthRequestInterceptor authRequestInterceptor, ErrorDecoder customErrorDecoder) {
        if (baseUrl == null || baseUrl.isBlank()) {
            throw new IllegalArgumentException("baseUrl must not be null or empty");
        }

        var decoder = new Jackson3Decoder(createJsonMapper());

        var apiClientBuilder = feign.Feign.builder()
                .decoder(decoder)
                .encoder(new Jackson3Encoder());
        if (customErrorDecoder != null) {
            apiClientBuilder.errorDecoder(customErrorDecoder);
        }
        else {
            apiClientBuilder.errorDecoder(new ResponseErrorDecoder());
        }
        if (authRequestInterceptor != null) {
            apiClientBuilder.requestInterceptor(authRequestInterceptor);
        }

        var apiClient = apiClientBuilder.target(clientClass, baseUrl);

        return apiClient;
    }


    /**
     * Mapper of the Feign decoders: unknown properties are ignored (like {@link Jackson3Decoder} does by default) and,
     * like with Jackson 2, nulls in Kotlin collections and missing primitives are accepted.
     */
    public static JsonMapper createJsonMapper() {
        return JsonMapper.builder()
                .addModule(new KotlinModule.Builder()
                        .disable(KotlinFeature.StrictNullChecks)
                        .build())
                .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .disable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
                .build();
    }
}
