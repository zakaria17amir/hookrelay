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

@RestController
class EventController {

    private static final int MAX_PAYLOAD_BYTES = 65_536;

    private final EventService service;

    EventController(EventService service) {
        this.service = service;
    }

    record CreateRequest(
            @NotBlank @Size(max = 100) String type,
            @NotBlank @Size(max = 100) String customerId,
            @NotNull JsonNode payload) {
    }

    record CreatedResponse(UUID id) {
    }

    record EventResponse(UUID id, String type, String customerId, JsonNode payload, Instant createdAt,
            boolean published) {
    }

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

    @GetMapping("/events/{id}")
    EventResponse get(@PathVariable UUID id) {
        Event e = service.get(id);
        return new EventResponse(e.getId(), e.getType(), e.getCustomerId(), e.getPayload(), e.getCreatedAt(),
                e.isPublished());
    }
}
