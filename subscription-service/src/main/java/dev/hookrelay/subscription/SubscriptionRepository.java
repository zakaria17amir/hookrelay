package dev.hookrelay.subscription;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

interface SubscriptionRepository extends JpaRepository<Subscription, UUID> {

    List<Subscription> findByCustomerId(String customerId);

    @Query("select s from Subscription s join s.eventTypes et "
            + "where s.customerId = :customerId and s.active = true and et = :eventType")
    List<Subscription> findActiveByCustomerIdAndEventType(String customerId, String eventType);
}
