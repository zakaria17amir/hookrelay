package dev.hookrelay.delivery.domain;

/**
 * Lifecycle state of a {@link Delivery}.
 */
public enum DeliveryStatus {

    /** Waiting to be sent or retried. */
    PENDING,

    /** The receiver answered with a 2xx status. */
    DELIVERED,

    /** All attempts failed; the delivery is only sent again after an explicit resend. */
    DEAD
}
