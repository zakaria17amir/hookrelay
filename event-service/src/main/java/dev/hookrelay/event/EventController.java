package dev.hookrelay.event;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;

/**
 * HTTP API for submitting and reading events.
 */
@RestController
class EventController {

    private static final int MAX_PAYLOAD_BYTES = 65_536;

    private final EventService service;

    EventController(EventService service) {
        this.service = service;
    }

    /**
     * Request body of {@code POST /events}.
     *
     * @param type the event type, at most 100 characters
     * @param customerId the customer the event belongs to, at most 100 characters
     * @param payload a JSON object of at most 64 KB when serialized
     */
    record CreateRequest(
            @NotBlank @Size(max = 100) String type,
            @NotBlank @Size(max = 100) String customerId,
            @NotNull JsonNode payload) {
    }

    /**
     * Response body of {@code POST /events}.
     *
     * @param id the id of the stored event
     */
    record CreatedResponse(UUID id) {
    }

    /**
     * Response body of {@code GET /events/{id}}.
     *
     * @param id the event id
     * @param type the event type
     * @param customerId the customer the event belongs to
     * @param payload the event payload
     * @param createdAt when the event was accepted
     * @param published whether the event has been handed to Kafka
     */
    record EventResponse(UUID id, String type, String customerId, JsonNode payload, Instant createdAt,
            boolean published) {
    }

    /**
     * Accepts an event.
     *
     * @param idempotencyKey the sender-chosen key, 1 to 255 characters
     * @param request the validated request body
     * @return 202 with the new event id, or 200 with the original id if the key was seen before
     * @throws org.springframework.web.server.ResponseStatusException with status 400 if the payload is not an object or exceeds 64 KB
     */
    @PostMapping("/events")
    ResponseEntity<CreatedResponse> create(
            @RequestHeader("Idempotency-Key") @NotBlank @Size(max = 255) String idempotencyKey,
            @Valid @RequestBody CreateRequest request) {
        JsonNode payload = request.payload();
        if (!payload.isObject() || payload.toString().getBytes(StandardCharsets.UTF_8).length > MAX_PAYLOAD_BYTES) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "payload must be an object of at most 64 KB");
        }
        EventService.AcceptResult result =
                service.accept(idempotencyKey, request.type(), request.customerId(), payload);
        return ResponseEntity.status(result.created() ? HttpStatus.ACCEPTED : HttpStatus.OK)
                .body(new CreatedResponse(result.id()));
    }

    /**
     * Returns an event.
     *
     * @param id the event id
     * @return the event; 404 if the id is unknown
     */
    @GetMapping("/events/{id}")
    EventResponse get(@PathVariable UUID id) {
        Event e = service.get(id);
        return new EventResponse(e.getId(), e.getType(), e.getCustomerId(), e.getPayload(), e.getCreatedAt(),
                e.isPublished());
    }
}
