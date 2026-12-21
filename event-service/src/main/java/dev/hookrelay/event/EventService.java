package dev.hookrelay.event;

import java.util.UUID;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;

@Service
class EventService {

    record AcceptResult(UUID id, boolean created) {
    }

    private final EventRepository repository;

    EventService(EventRepository repository) {
        this.repository = repository;
    }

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

    Event get(UUID id) {
        return repository.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }
}
