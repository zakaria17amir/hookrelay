package dev.hookrelay.event.outbox;

import java.time.Instant;
import java.util.UUID;

import dev.hookrelay.event.Event;
import tools.jackson.databind.JsonNode;

/**
 * Kafka message value describing an accepted event.
 *
 * @param id the event id
 * @param type the event type
 * @param customerId the customer the event belongs to
 * @param payload the event payload
 * @param createdAt when the event was accepted
 */
public record EventMessage(UUID id, String type, String customerId, JsonNode payload, Instant createdAt) {

    /**
     * Builds the message for an event.
     *
     * @param event the stored event
     * @return the message
     */
    public static EventMessage from(Event event) {
        return new EventMessage(event.getId(), event.getType(), event.getCustomerId(), event.getPayload(),
                event.getCreatedAt());
    }
}
