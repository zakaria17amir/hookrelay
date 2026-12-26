package dev.hookrelay.delivery.api;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonInclude;
import dev.hookrelay.delivery.domain.Delivery;
import dev.hookrelay.delivery.domain.DeliveryStatus;
import dev.hookrelay.delivery.sending.DeliveryAttempt;

/**
 * Public view of a delivery. It never contains the signing secret or the payload.
 *
 * @param id the delivery id
 * @param eventId the event being delivered
 * @param subscriptionId the subscription that receives it
 * @param customerId the owning customer
 * @param eventType the event type
 * @param url the webhook endpoint
 * @param status the delivery state
 * @param attemptCount how many attempts have been made since the last resend
 * @param nextAttemptAt when the next attempt is due
 * @param createdAt when the delivery was created
 * @param deliveredAt when the delivery succeeded, or {@code null}
 * @param attempts the attempts oldest first, or {@code null} (omitted) in list responses
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record DeliveryView(UUID id, UUID eventId, UUID subscriptionId, String customerId, String eventType, String url,
        DeliveryStatus status, int attemptCount, Instant nextAttemptAt, Instant createdAt, Instant deliveredAt,
        List<AttemptView> attempts) {

    /**
     * Builds the view used in lists, without attempts.
     *
     * @param d the delivery
     * @return the view
     */
    public static DeliveryView summary(Delivery d) {
        return of(d, null);
    }

    /**
     * Builds the full view, including the attempt log.
     *
     * @param d the delivery
     * @param attempts the delivery's attempts, oldest first
     * @return the view
     */
    public static DeliveryView detail(Delivery d, List<DeliveryAttempt> attempts) {
        return of(d, attempts.stream().map(AttemptView::of).toList());
    }

    private static DeliveryView of(Delivery d, List<AttemptView> attempts) {
        return new DeliveryView(d.id(), d.eventId(), d.subscriptionId(), d.customerId(), d.eventType(), d.url(),
                d.status(), d.attemptCount(), d.nextAttemptAt(), d.createdAt(), d.deliveredAt(), attempts);
    }
}
