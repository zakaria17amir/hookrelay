package dev.hookrelay.event.outbox;

import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;

/**
 * Declares the topic the relay publishes to, so it exists before the first send.
 */
@Configuration
public class KafkaTopicConfig {

    /** Name of the topic that carries accepted events. */
    public static final String TOPIC = "webhook.events";

    /**
     * Declares {@link #TOPIC} with 3 partitions and 1 replica.
     *
     * @return the topic definition
     */
    @Bean
    NewTopic webhookEventsTopic() {
        return TopicBuilder.name(TOPIC).partitions(3).replicas(1).build();
    }
}
