package org.eclipse.slm.common.messaging;

import org.springframework.amqp.core.Message;
import org.springframework.amqp.support.converter.JacksonJsonMessageConverter;
import org.springframework.amqp.support.converter.MessageConversionException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.module.kotlin.KotlinFeature;
import tools.jackson.module.kotlin.KotlinModule;

/**
 * JSON conversion of SLM event messages, shared by all senders ({@link GenericMessageSender}) and listeners
 * ({@link GenericMessageListener}).
 * <p>
 * The mapper behaves like the one of the REST APIs (see {@code JacksonConfig}): Kotlin module without
 * {@link KotlinFeature#StrictNullChecks}, missing primitives get their default value and unknown properties are
 * ignored.
 */
public final class MessageConverters {

    private static final JsonMapper JSON_MAPPER = JsonMapper.builder()
            .addModule(new KotlinModule.Builder()
                    .disable(KotlinFeature.StrictNullChecks)
                    .build())
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .disable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
            .build();

    private MessageConverters() {
    }

    /**
     * Converter for sending events. It writes the JSON body and the {@code __TypeId__} header.
     */
    public static JacksonJsonMessageConverter json() {
        return new JacksonJsonMessageConverter(JSON_MAPPER);
    }

    /**
     * Reads the body of a received event as the given type.
     * <p>
     * The {@code __TypeId__} header is deliberately not used: since Spring AMQP 4 the converter only instantiates
     * classes of explicitly trusted packages from it, and the listener knows the expected type anyway.
     *
     * @throws MessageConversionException if the body is not a valid event of the given type
     */
    public static <T> T read(Message message, Class<T> type) {
        try {
            return JSON_MAPPER.readValue(message.getBody(), type);
        } catch (JacksonException e) {
            throw new MessageConversionException("Failed to read message as " + type.getName(), e);
        }
    }
}
