package dev.hookrelay.delivery.sending;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

/**
 * Persistence access for {@link DeliveryAttempt}.
 */
public interface DeliveryAttemptRepository extends JpaRepository<DeliveryAttempt, UUID> {

    /**
     * Lists the attempts of a delivery, oldest first.
     *
     * Ordering by time first keeps the log in order even after a resend restarts the attempt numbers.
     *
     * @param deliveryId the delivery id
     * @return the delivery's attempts
     */
    List<DeliveryAttempt> findByDeliveryIdOrderByAttemptedAtAscAttemptNumberAsc(UUID deliveryId);
}
