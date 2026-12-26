package dev.hookrelay.delivery.api;

import java.time.Instant;
import java.util.UUID;

import dev.hookrelay.delivery.sending.DeliveryAttempt;

/**
 * Public view of one send attempt.
 *
 * @param id the attempt id
 * @param attemptNumber the number of the attempt, starting at 1
 * @param attemptedAt when the attempt was made
 * @param responseStatus the HTTP status, or {@code null} if no response arrived
 * @param error a description of the failure, or {@code null}
 * @param durationMs how long the attempt took in milliseconds
 */
public record AttemptView(UUID id, int attemptNumber, Instant attemptedAt, Integer responseStatus, String error,
        long durationMs) {

    /**
     * Maps an attempt to its public view.
     *
     * @param attempt the attempt
     * @return the view
     */
    public static AttemptView of(DeliveryAttempt attempt) {
        return new AttemptView(attempt.id(), attempt.attemptNumber(), attempt.attemptedAt(), attempt.responseStatus(),
                attempt.error(), attempt.durationMs());
    }
}
