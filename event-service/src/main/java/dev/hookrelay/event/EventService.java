package dev.hookrelay.event;

import java.util.UUID;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;

/**
 * Accepts events idempotently and reads them back.
 */
@Service
class EventService {

    /**
     * Outcome of {@link #accept}.
     *
     * @param id the id of the stored event
     * @param created {@code true} if this call stored a new event, {@code false} if the key was already known
     */
    record AcceptResult(UUID id, boolean created) {
    }

    private final EventRepository repository;

    EventService(EventRepository repository) {
        this.repository = repository;
    }

    /**
     * Stores an event unless its idempotency key has been seen before.
     *
     * Not transactional on purpose: when two requests race on the same key, the loser's insert fails on the
     * unique constraint and it then reads the winner's row in a fresh lookup.
     *
     * @param idempotencyKey the key supplied by the sender
     * @param type the event type
     * @param customerId the customer the event belongs to
     * @param payload the event payload, a JSON object
     * @return the event id and whether it was newly created
     */
    AcceptResult accept(String idempotencyKey, String type, String customerId, JsonNode payload) {
        var existing = repository.findByIdempotencyKey(idempotencyKey);
        if (existing.isPresent()) {
            return new AcceptResult(existing.get().getId(), false);
        }
        try {
            return new AcceptResult(
                    repository.saveAndFlush(new Event(idempotencyKey, type, customerId, payload)).getId(), true);
        } catch (DataIntegrityViolationException e) {
            return new AcceptResult(repository.findByIdempotencyKey(idempotencyKey).orElseThrow().getId(), false);
        }
    }

    /**
     * Returns an event by id.
     *
     * @param id the event id
     * @return the event
     * @throws org.springframework.web.server.ResponseStatusException with status 404 if no such event exists
     */
    Event get(UUID id) {
        return repository.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }
}
