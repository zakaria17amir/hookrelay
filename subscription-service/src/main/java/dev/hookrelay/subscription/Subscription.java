package dev.hookrelay.subscription;

import java.time.Instant;
import java.util.Set;
import java.util.UUID;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.Table;

/**
 * A customer URL that receives events of the listed types.
 *
 * Matching on event type is exact. A subscription is never deleted; {@link #deactivate()} turns it off.
 */
@Entity
@Table(name = "subscriptions")
class Subscription {

    @Id
    private UUID id;

    @Column(name = "customer_id")
    private String customerId;

    private String url;

    private String secret;

    private boolean active;

    @Column(name = "created_at")
    private Instant createdAt;

    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "subscription_event_types", joinColumns = @JoinColumn(name = "subscription_id"))
    @Column(name = "event_type")
    private Set<String> eventTypes;

    protected Subscription() {
    }

    /**
     * Creates an active subscription with a new id.
     *
     * @param customerId the owning customer
     * @param url the webhook endpoint
     * @param secret the signing secret
     * @param eventTypes the exact event types to receive
     */
    Subscription(String customerId, String url, String secret, Set<String> eventTypes) {
        this.id = UUID.randomUUID();
        this.customerId = customerId;
        this.url = url;
        this.secret = secret;
        this.eventTypes = eventTypes;
        this.active = true;
        this.createdAt = Instant.now();
    }

    /**
     * Marks this subscription as inactive so it no longer matches events.
     */
    void deactivate() {
        active = false;
    }

    UUID getId() {
        return id;
    }

    String getCustomerId() {
        return customerId;
    }

    String getUrl() {
        return url;
    }

    String getSecret() {
        return secret;
    }

    boolean isActive() {
        return active;
    }

    Instant getCreatedAt() {
        return createdAt;
    }

    Set<String> getEventTypes() {
        return eventTypes;
    }
}
