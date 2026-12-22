package dev.hookrelay.event;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import tools.jackson.databind.JsonNode;

/**
 * An event accepted from the sender application.
 *
 * The row doubles as an outbox entry: {@code publishedAt} stays {@code null} until the event has been handed to Kafka.
 */
@Entity
@Table(name = "events")
public class Event {

    @Id
    private UUID id;

    @Column(name = "idempotency_key")
    private String idempotencyKey;

    private String type;

    @Column(name = "customer_id")
    private String customerId;

    @JdbcTypeCode(SqlTypes.JSON)
    private JsonNode payload;

    @Column(name = "created_at")
    private Instant createdAt;

    @Column(name = "published_at")
    private Instant publishedAt;

    protected Event() {
    }

    /**
     * Creates an unpublished event with a new id.
     *
     * @param idempotencyKey the key supplied by the sender
     * @param type the event type
     * @param customerId the customer the event belongs to
     * @param payload the event payload, a JSON object
     */
    Event(String idempotencyKey, String type, String customerId, JsonNode payload) {
        this.id = UUID.randomUUID();
        this.idempotencyKey = idempotencyKey;
        this.type = type;
        this.customerId = customerId;
        this.payload = payload;
        this.createdAt = Instant.now();
    }

    /**
     * Records that the event has been published.
     *
     * @param now the publication time
     */
    public void markPublished(Instant now) {
        publishedAt = now;
    }

    /**
     * Tells whether the event has been published.
     *
     * @return {@code true} once {@link #markPublished} has been called
     */
    public boolean isPublished() {
        return publishedAt != null;
    }

    public UUID getId() {
        return id;
    }

    public String getType() {
        return type;
    }

    public String getCustomerId() {
        return customerId;
    }

    public JsonNode getPayload() {
        return payload;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    /**
     * Returns the publication time.
     *
     * @return when the event was published, or {@code null} if it has not been
     */
    public Instant getPublishedAt() {
        return publishedAt;
    }
}
