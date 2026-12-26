package dev.hookrelay.delivery.sending;

import java.time.Instant;
import java.util.List;

import dev.hookrelay.delivery.domain.Delivery;
import dev.hookrelay.delivery.domain.DeliveryRepository;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Claims due deliveries so that each one is sent by only one poller.
 */
@Component
public class DeliveryClaimer {

    private static final long LEASE_SECONDS = 60;

    private final DeliveryRepository repository;

    /**
     * Creates the claimer.
     *
     * @param repository source of due deliveries
     */
    public DeliveryClaimer(DeliveryRepository repository) {
        this.repository = repository;
    }

    /**
     * Claims due deliveries by moving their next attempt 60 seconds ahead.
     *
     * Rows locked by a concurrent claimer are skipped. If the claiming instance dies before recording a result, the
     * delivery becomes due again when the lease expires.
     *
     * @param now the current time
     * @param limit the maximum number of deliveries to claim
     * @return the claimed deliveries
     */
    @Transactional
    public List<Delivery> claimDue(Instant now, int limit) {
        List<Delivery> due = repository.findDueBatch(now, limit);
        due.forEach(d -> d.leaseUntil(now.plusSeconds(LEASE_SECONDS)));
        return due;
    }
}
