package dev.hookrelay.event;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

/**
 * Persistence access for {@link Event}.
 */
public interface EventRepository extends JpaRepository<Event, UUID> {

    /**
     * Finds the event stored under an idempotency key.
     *
     * @param idempotencyKey the key supplied by the sender
     * @return the event, if one exists
     */
    Optional<Event> findByIdempotencyKey(String idempotencyKey);

    /**
     * Locks and returns the oldest unpublished events, at most 100.
     *
     * Rows locked by another transaction are skipped, so concurrent relays never take the same event.
     *
     * @return unpublished events, oldest first
     */
    @Query(value = "SELECT * FROM events WHERE published_at IS NULL ORDER BY created_at LIMIT 100 FOR UPDATE SKIP LOCKED",
            nativeQuery = true)
    List<Event> findPendingBatch();
}
