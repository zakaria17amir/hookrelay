package dev.hookrelay.subscription;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
class SubscriptionController {

    private final SubscriptionService service;

    SubscriptionController(SubscriptionService service) {
        this.service = service;
    }

    record CreateRequest(
            @NotBlank @Size(max = 100) String customerId,
            @NotBlank @Size(max = 2000) String url,
            @NotNull @Size(min = 1, max = 20) Set<@NotBlank @Size(max = 100) String> eventTypes) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record SubscriptionResponse(
            UUID id, String customerId, String url, Set<String> eventTypes, boolean active, String secret) {

        static SubscriptionResponse of(Subscription s, boolean withSecret) {
            return new SubscriptionResponse(s.getId(), s.getCustomerId(), s.getUrl(), s.getEventTypes(),
                    s.isActive(), withSecret ? s.getSecret() : null);
        }
    }

    record InternalSubscription(UUID id, String url, String secret) {
    }

    @PostMapping("/subscriptions")
    @ResponseStatus(HttpStatus.CREATED)
    SubscriptionResponse create(@Valid @RequestBody CreateRequest request) {
        return SubscriptionResponse.of(
                service.create(request.customerId(), request.url(), request.eventTypes()), true);
    }

    @GetMapping("/subscriptions")
    List<SubscriptionResponse> list(@RequestParam @NotBlank String customerId) {
        return service.listByCustomer(customerId).stream()
                .map(s -> SubscriptionResponse.of(s, false))
                .toList();
    }

    @GetMapping("/internal/subscriptions")
    List<InternalSubscription> lookup(@RequestParam @NotBlank String customerId,
            @RequestParam @NotBlank String eventType) {
        return service.findActiveTargets(customerId, eventType).stream()
                .map(s -> new InternalSubscription(s.getId(), s.getUrl(), s.getSecret()))
                .toList();
    }

    @DeleteMapping("/subscriptions/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(@PathVariable UUID id) {
        service.deactivate(id);
    }
}
