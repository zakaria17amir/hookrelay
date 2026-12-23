package dev.hookrelay.delivery.domain;

import java.time.Instant;
import java.util.UUID;

/**
 * One event to be delivered to one subscription, with its retry state.
 *
 * It carries everything needed to send, so sending never depends on another service.
 */
public class Delivery {

    private final UUID id;
    private final UUID eventId;
    private final UUID subscriptionId;
    private final String customerId;
    private final String eventType;
    private final String url;
    private final String secret;
    private final String payload;
    private final Instant eventCreatedAt;
    private final Instant createdAt;
    private DeliveryStatus status;
    private int attemptCount;
    private Instant nextAttemptAt;
    private Instant deliveredAt;

    private Delivery(UUID eventId, UUID subscriptionId, String customerId, String eventType, String url, String secret,
            String payload, Instant eventCreatedAt, Instant now) {
        this.id = UUID.randomUUID();
        this.eventId = eventId;
        this.subscriptionId = subscriptionId;
        this.customerId = customerId;
        this.eventType = eventType;
        this.url = url;
        this.secret = secret;
        this.payload = payload;
        this.eventCreatedAt = eventCreatedAt;
        this.createdAt = now;
        this.status = DeliveryStatus.PENDING;
        this.nextAttemptAt = now;
    }

    /**
     * Creates a delivery that is due immediately.
     *
     * @param eventId the event to deliver
     * @param subscriptionId the subscription that receives it
     * @param customerId the owning customer
     * @param eventType the event type
     * @param url the webhook endpoint
     * @param secret the signing secret
     * @param payloadJson the event payload as JSON
     * @param eventCreatedAt when the event was accepted
     * @param now the current time
     * @return a {@link DeliveryStatus#PENDING} delivery with no attempts
     */
    public static Delivery pending(UUID eventId, UUID subscriptionId, String customerId, String eventType, String url,
            String secret, String payloadJson, Instant eventCreatedAt, Instant now) {
        return new Delivery(eventId, subscriptionId, customerId, eventType, url, secret, payloadJson, eventCreatedAt,
                now);
    }

    /**
     * Postpones the next attempt so that no other poller claims this delivery meanwhile.
     *
     * @param until the lease end
     */
    public void leaseUntil(Instant until) {
        nextAttemptAt = until;
    }

    /**
     * Records a successful attempt.
     *
     * @param now the time of the attempt
     */
    public void recordSuccess(Instant now) {
        attemptCount++;
        status = DeliveryStatus.DELIVERED;
        deliveredAt = now;
    }

    /**
     * Records a failed attempt and either schedules a retry or gives up.
     *
     * @param policy decides the next attempt time
     * @param now the time of the attempt
     */
    public void recordFailure(RetryPolicy policy, Instant now) {
        attemptCount++;
        policy.nextAttemptAt(attemptCount, now).ifPresentOrElse(
                next -> nextAttemptAt = next,
                () -> status = DeliveryStatus.DEAD);
    }

    /**
     * Makes a finished delivery due again from scratch.
     *
     * @param now the time the delivery becomes due
     * @throws IllegalStateException if the delivery is still {@link DeliveryStatus#PENDING}
     */
    public void resend(Instant now) {
        if (status == DeliveryStatus.PENDING) {
            throw new IllegalStateException("delivery is already pending");
        }
        status = DeliveryStatus.PENDING;
        attemptCount = 0;
        nextAttemptAt = now;
        deliveredAt = null;
    }

    public UUID id() {
        return id;
    }

    public UUID eventId() {
        return eventId;
    }

    public UUID subscriptionId() {
        return subscriptionId;
    }

    public String customerId() {
        return customerId;
    }

    public String eventType() {
        return eventType;
    }

    public String url() {
        return url;
    }

    public String secret() {
        return secret;
    }

    public String payload() {
        return payload;
    }

    public Instant eventCreatedAt() {
        return eventCreatedAt;
    }

    public Instant createdAt() {
        return createdAt;
    }

    public DeliveryStatus status() {
        return status;
    }

    public int attemptCount() {
        return attemptCount;
    }

    public Instant nextAttemptAt() {
        return nextAttemptAt;
    }

    public Instant deliveredAt() {
        return deliveredAt;
    }
}
