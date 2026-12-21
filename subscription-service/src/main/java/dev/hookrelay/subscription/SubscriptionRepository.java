package dev.hookrelay.subscription;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

/**
 * Persistence access for {@link Subscription}.
 */
interface SubscriptionRepository extends JpaRepository<Subscription, UUID> {

    /**
     * Returns all subscriptions of a customer, active or not.
     *
     * @param customerId the owning customer
     * @return the customer's subscriptions
     */
    List<Subscription> findByCustomerId(String customerId);

    /**
     * Returns the active subscriptions of a customer whose event types contain the given type.
     *
     * @param customerId the owning customer
     * @param eventType the exact event type to match
     * @return matching active subscriptions
     */
    @Query("select s from Subscription s join s.eventTypes et "
            + "where s.customerId = :customerId and s.active = true and et = :eventType")
    List<Subscription> findActiveByCustomerIdAndEventType(String customerId, String eventType);
}
