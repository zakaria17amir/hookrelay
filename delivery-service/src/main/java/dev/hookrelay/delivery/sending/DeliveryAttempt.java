package dev.hookrelay.delivery.sending;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * One try at sending a delivery. Rows are only ever inserted.
 */
@Entity
@Table(name = "delivery_attempts")
public class DeliveryAttempt {

    private static final int MAX_ERROR_LENGTH = 500;

    @Id
    private UUID id;

    @Column(name = "delivery_id")
    private UUID deliveryId;

    @Column(name = "attempt_number")
    private int attemptNumber;

    @Column(name = "attempted_at")
    private Instant attemptedAt;

    @Column(name = "response_status")
    private Integer responseStatus;

    private String error;

    @Column(name = "duration_ms")
    private long durationMs;

    protected DeliveryAttempt() {
    }

    /**
     * Creates an attempt record with a new id.
     *
     * @param deliveryId the delivery that was sent
     * @param attemptNumber the number of this attempt, starting at 1
     * @param attemptedAt when the attempt was made
     * @param responseStatus the HTTP status, or {@code null} if no response arrived
     * @param error a description of the failure, or {@code null}; cut to 500 characters
     * @param durationMs how long the attempt took in milliseconds
     */
    public DeliveryAttempt(UUID deliveryId, int attemptNumber, Instant attemptedAt, Integer responseStatus,
            String error, long durationMs) {
        this.id = UUID.randomUUID();
        this.deliveryId = deliveryId;
        this.attemptNumber = attemptNumber;
        this.attemptedAt = attemptedAt;
        this.responseStatus = responseStatus;
        this.error = error != null && error.length() > MAX_ERROR_LENGTH ? error.substring(0, MAX_ERROR_LENGTH) : error;
        this.durationMs = durationMs;
    }

    public UUID id() {
        return id;
    }

    public UUID deliveryId() {
        return deliveryId;
    }

    public int attemptNumber() {
        return attemptNumber;
    }

    public Instant attemptedAt() {
        return attemptedAt;
    }

    public Integer responseStatus() {
        return responseStatus;
    }

    public String error() {
        return error;
    }

    public long durationMs() {
        return durationMs;
    }
}
