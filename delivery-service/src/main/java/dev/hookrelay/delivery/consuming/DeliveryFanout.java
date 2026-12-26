package dev.hookrelay.delivery.consuming;

import java.time.Instant;
import java.util.List;

import dev.hookrelay.delivery.domain.Delivery;
import dev.hookrelay.delivery.domain.DeliveryRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * Creates one delivery per subscription that wants an event.
 */
@Service
public class DeliveryFanout {

    private final SubscriptionClient subscriptionClient;
    private final DeliveryRepository repository;
    private final JsonMapper jsonMapper;
    private final TransactionTemplate transactionTemplate;

    /**
     * Creates the fan-out.
     *
     * @param subscriptionClient finds the matching subscriptions
     * @param repository stores the deliveries
     * @param jsonMapper serializes the payload
     * @param transactionTemplate runs the inserts in one transaction
     */
    public DeliveryFanout(SubscriptionClient subscriptionClient, DeliveryRepository repository, JsonMapper jsonMapper,
            TransactionTemplate transactionTemplate) {
        this.subscriptionClient = subscriptionClient;
        this.repository = repository;
        this.jsonMapper = jsonMapper;
        this.transactionTemplate = transactionTemplate;
    }

    /**
     * Stores a pending delivery for every matching subscription, skipping ones that already exist.
     *
     * The subscription lookup happens before the transaction starts, so no database connection is held while waiting
     * for another service.
     *
     * @param event the accepted event
     * @return the number of deliveries newly created
     */
    public int createDeliveries(EventMessage event) {
        List<SubscriptionTarget> targets = subscriptionClient.findMatching(event.customerId(), event.type());
        if (targets.isEmpty()) {
            return 0;
        }
        String payload = jsonMapper.writeValueAsString(event.payload());
        Instant now = Instant.now();
        return transactionTemplate.execute(status -> targets.stream()
                .mapToInt(target -> repository.insertIfAbsent(Delivery.pending(event.id(), target.id(),
                        event.customerId(), event.type(), target.url(), target.secret(), payload, event.createdAt(),
                        now)))
                .sum());
    }
}
