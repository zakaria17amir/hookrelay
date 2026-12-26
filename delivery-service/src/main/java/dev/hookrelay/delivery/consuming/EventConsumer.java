package dev.hookrelay.delivery.consuming;

import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * Listens to the {@code webhook.events} topic.
 */
@Component
public class EventConsumer {

    private final DeliveryFanout fanout;

    /**
     * Creates the consumer.
     *
     * @param fanout creates the deliveries for each event
     */
    public EventConsumer(DeliveryFanout fanout) {
        this.fanout = fanout;
    }

    /**
     * Handles one event message. A failure is retried by the container's error handler.
     *
     * @param event the event published by the event service
     */
    @KafkaListener(topics = "webhook.events", groupId = "delivery-service")
    public void onEvent(EventMessage event) {
        fanout.createDeliveries(event);
    }
}
