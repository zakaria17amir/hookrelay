package dev.hookrelay.event;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

/**
 * Persistence access for {@link Event}.
 */
interface EventRepository extends JpaRepository<Event, UUID> {

    /**
     * Finds the event stored under an idempotency key.
     *
     * @param idempotencyKey the key supplied by the sender
     * @return the event, if one exists
     */
    Optional<Event> findByIdempotencyKey(String idempotencyKey);
}
