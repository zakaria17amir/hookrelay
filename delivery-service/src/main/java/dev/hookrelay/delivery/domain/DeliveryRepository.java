package dev.hookrelay.delivery.domain;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Persistence access for {@link Delivery}.
 */
public interface DeliveryRepository extends JpaRepository<Delivery, UUID>, JpaSpecificationExecutor<Delivery> {

    /**
     * Inserts a delivery unless one already exists for the same event and subscription.
     *
     * @param delivery the delivery to insert
     * @return 1 if a row was inserted, 0 if it already existed
     */
    @Modifying
    @Query(value = """
            INSERT INTO deliveries (id, event_id, subscription_id, customer_id, event_type, url, secret, payload,
                                    event_created_at, status, attempt_count, next_attempt_at, created_at)
            VALUES (:#{#delivery.id()}, :#{#delivery.eventId()}, :#{#delivery.subscriptionId()},
                    :#{#delivery.customerId()}, :#{#delivery.eventType()}, :#{#delivery.url()},
                    :#{#delivery.secret()}, CAST(:#{#delivery.payload()} AS jsonb), :#{#delivery.eventCreatedAt()},
                    :#{#delivery.status().name()}, :#{#delivery.attemptCount()}, :#{#delivery.nextAttemptAt()},
                    :#{#delivery.createdAt()})
            ON CONFLICT (event_id, subscription_id) DO NOTHING
            """, nativeQuery = true)
    int insertIfAbsent(@Param("delivery") Delivery delivery);

    /**
     * Locks and returns pending deliveries that are due, oldest due time first.
     *
     * Rows locked by another transaction are skipped, so concurrent pollers never take the same delivery.
     *
     * @param now the current time
     * @param limit the maximum number of rows
     * @return due deliveries
     */
    @Query(value = """
            SELECT * FROM deliveries
            WHERE status = 'PENDING' AND next_attempt_at <= :now
            ORDER BY next_attempt_at
            LIMIT :limit
            FOR UPDATE SKIP LOCKED
            """, nativeQuery = true)
    List<Delivery> findDueBatch(@Param("now") Instant now, @Param("limit") int limit);

    /**
     * Finds the deliveries created for an event.
     *
     * @param eventId the event id
     * @return the event's deliveries
     */
    List<Delivery> findByEventId(UUID eventId);
}
