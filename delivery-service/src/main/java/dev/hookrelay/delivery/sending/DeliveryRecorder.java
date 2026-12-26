package dev.hookrelay.delivery.sending;

import java.time.Instant;
import java.util.UUID;

import dev.hookrelay.delivery.domain.Delivery;
import dev.hookrelay.delivery.domain.DeliveryRepository;
import dev.hookrelay.delivery.domain.RetryPolicy;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Applies the outcome of an attempt to its delivery and logs the attempt.
 */
@Component
public class DeliveryRecorder {

    private final DeliveryRepository deliveryRepository;
    private final DeliveryAttemptRepository attemptRepository;
    private final RetryPolicy retryPolicy;

    /**
     * Creates the recorder.
     *
     * @param deliveryRepository stores the delivery state
     * @param attemptRepository stores the attempt log
     * @param retryPolicy decides the next attempt after a failure
     */
    public DeliveryRecorder(DeliveryRepository deliveryRepository, DeliveryAttemptRepository attemptRepository,
            RetryPolicy retryPolicy) {
        this.deliveryRepository = deliveryRepository;
        this.attemptRepository = attemptRepository;
        this.retryPolicy = retryPolicy;
    }

    /**
     * Records an attempt: the delivery becomes delivered, is scheduled for retry or dies, and the attempt is logged,
     * all in one transaction.
     *
     * @param deliveryId the delivery that was sent
     * @param result the outcome of the attempt
     * @param now the time of the attempt
     */
    @Transactional
    public void record(UUID deliveryId, AttemptResult result, Instant now) {
        Delivery delivery = deliveryRepository.findById(deliveryId).orElseThrow();
        if (result.success()) {
            delivery.recordSuccess(now);
        } else {
            delivery.recordFailure(retryPolicy, now);
        }
        attemptRepository.save(new DeliveryAttempt(deliveryId, delivery.attemptCount(), now, result.responseStatus(),
                result.error(), result.durationMs()));
    }
}
