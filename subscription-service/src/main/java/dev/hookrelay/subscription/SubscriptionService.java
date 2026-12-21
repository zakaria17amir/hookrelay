package dev.hookrelay.subscription;

import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * Creates, lists, looks up and deactivates subscriptions.
 */
@Service
class SubscriptionService {

    private final SecureRandom random = new SecureRandom();
    private final SubscriptionRepository repository;

    private final UrlPolicy urlPolicy;

    SubscriptionService(SubscriptionRepository repository, UrlPolicy urlPolicy) {
        this.repository = repository;
        this.urlPolicy = urlPolicy;
    }

    /**
     * Validates the URL, generates the signing secret and stores a new subscription.
     *
     * The secret is {@code whsec_} followed by 32 random bytes in lower-case hex.
     *
     * @param customerId the owning customer
     * @param url the webhook endpoint
     * @param eventTypes the exact event types to receive
     * @return the saved subscription, including its secret
     * @throws InvalidUrlException if the URL violates the URL policy
     */
    Subscription create(String customerId, String url, Set<String> eventTypes) {
        urlPolicy.validate(url);
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        String secret = "whsec_" + HexFormat.of().formatHex(bytes);
        return repository.save(new Subscription(customerId, url, secret, eventTypes));
    }

    /**
     * Lists a customer's subscriptions.
     *
     * @param customerId the owning customer
     * @return the customer's subscriptions
     */
    List<Subscription> listByCustomer(String customerId) {
        return repository.findByCustomerId(customerId);
    }

    /**
     * Finds the active subscriptions that should receive an event.
     *
     * @param customerId the customer the event belongs to
     * @param eventType the event type, matched exactly
     * @return matching active subscriptions
     */
    List<Subscription> findActiveTargets(String customerId, String eventType) {
        return repository.findActiveByCustomerIdAndEventType(customerId, eventType);
    }

    /**
     * Deactivates a subscription.
     *
     * @param id the subscription id
     * @throws org.springframework.web.server.ResponseStatusException with status 404 if no such subscription exists
     */
    @Transactional
    void deactivate(UUID id) {
        repository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND))
                .deactivate();
    }
}
