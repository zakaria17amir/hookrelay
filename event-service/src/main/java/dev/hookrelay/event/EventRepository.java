package dev.hookrelay.event;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

interface EventRepository extends JpaRepository<Event, UUID> {

    Optional<Event> findByIdempotencyKey(String idempotencyKey);
}
