package dev.hookrelay.delivery.consuming;

import java.time.Instant;
import java.util.UUID;

import tools.jackson.databind.JsonNode;

/**
 * Kafka message value describing an accepted event, as published by the event service.
 *
 * A message that violates the constraints below can never be processed, so deserialization fails and the message is
 * skipped instead of retried. The constructor throws {@link IllegalArgumentException} when a component is
 * missing or invalid.
 *
 * @param id the event id
 * @param type the event type, non-blank
 * @param customerId the customer the event belongs to, non-blank
 * @param payload the event payload, a JSON object
 * @param createdAt when the event was accepted
 */
public record EventMessage(UUID id, String type, String customerId, JsonNode payload, Instant createdAt) {

    /**
     * Validates the components.
     */
    public EventMessage {
        if (id == null || createdAt == null || type == null || type.isBlank() || customerId == null
                || customerId.isBlank() || payload == null || !payload.isObject()) {
            throw new IllegalArgumentException("invalid event message");
        }
    }
}
