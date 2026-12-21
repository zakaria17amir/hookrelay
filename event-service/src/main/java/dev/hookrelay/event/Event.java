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

@Entity
@Table(name = "events")
class Event {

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

    Event(String idempotencyKey, String type, String customerId, JsonNode payload) {
        this.id = UUID.randomUUID();
        this.idempotencyKey = idempotencyKey;
        this.type = type;
        this.customerId = customerId;
        this.payload = payload;
        this.createdAt = Instant.now();
    }

    void markPublished(Instant now) {
        publishedAt = now;
    }

    boolean isPublished() {
        return publishedAt != null;
    }

    UUID getId() {
        return id;
    }

    String getType() {
        return type;
    }

    String getCustomerId() {
        return customerId;
    }

    JsonNode getPayload() {
        return payload;
    }

    Instant getCreatedAt() {
        return createdAt;
    }
}
