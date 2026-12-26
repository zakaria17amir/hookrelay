package dev.hookrelay.delivery.consuming;

import org.springframework.boot.kafka.autoconfigure.DefaultKafkaConsumerFactoryCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.support.serializer.DeserializationException;
import org.springframework.kafka.support.serializer.ErrorHandlingDeserializer;
import org.springframework.kafka.support.serializer.JacksonJsonDeserializer;
import org.springframework.util.backoff.FixedBackOff;
import tools.jackson.databind.json.JsonMapper;

/**
 * Consumer settings on top of Spring Boot's Kafka auto-configuration, which supplies the broker address.
 */
@Configuration
public class KafkaConsumerConfig {

    /**
     * Decodes message values into {@link EventMessage}. A message that cannot be decoded reaches the error handler as
     * a {@link DeserializationException} instead of breaking the consumer.
     *
     * @param jsonMapper the application's JSON mapper
     * @return the consumer factory customizer
     */
    @Bean
    @SuppressWarnings({"unchecked", "rawtypes"})
    DefaultKafkaConsumerFactoryCustomizer eventMessageDeserializer(JsonMapper jsonMapper) {
        return factory -> ((DefaultKafkaConsumerFactory) factory).setValueDeserializerSupplier(
                () -> new ErrorHandlingDeserializer<>(
                        new JacksonJsonDeserializer<>(EventMessage.class, jsonMapper, false)));
    }

    /**
     * Retries failures every 2 seconds without limit, so the partition waits until a dependency is back, but skips
     * messages that can never succeed.
     *
     * @return the error handler
     */
    @Bean
    DefaultErrorHandler kafkaErrorHandler() {
        DefaultErrorHandler handler = new DefaultErrorHandler(new FixedBackOff(2000L, FixedBackOff.UNLIMITED_ATTEMPTS));
        handler.addNotRetryableExceptions(DeserializationException.class, IllegalArgumentException.class);
        return handler;
    }
}
