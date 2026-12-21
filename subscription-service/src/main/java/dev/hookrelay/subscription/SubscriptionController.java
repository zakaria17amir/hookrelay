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

/**
 * HTTP API for managing subscriptions and for the internal lookup used by the delivery service.
 */
@RestController
class SubscriptionController {

    private final SubscriptionService service;

    SubscriptionController(SubscriptionService service) {
        this.service = service;
    }

    /**
     * Request body of {@code POST /subscriptions}.
     *
     * @param customerId the owning customer, at most 100 characters
     * @param url the webhook endpoint, at most 2000 characters
     * @param eventTypes 1 to 20 non-blank event types, each at most 100 characters
     */
    record CreateRequest(
            @NotBlank @Size(max = 100) String customerId,
            @NotBlank @Size(max = 2000) String url,
            @NotNull @Size(min = 1, max = 20) Set<@NotBlank @Size(max = 100) String> eventTypes) {
    }

    /**
     * Public view of a subscription; {@code secret} is only present in the response to creation.
     *
     * @param id the subscription id
     * @param customerId the owning customer
     * @param url the webhook endpoint
     * @param eventTypes the subscribed event types
     * @param active whether the subscription is active
     * @param secret the signing secret, or {@code null} when it must not be exposed
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record SubscriptionResponse(
            UUID id, String customerId, String url, Set<String> eventTypes, boolean active, String secret) {

        /**
         * Maps an entity to its public view.
         *
         * @param s the subscription
         * @param withSecret whether to include the signing secret
         * @return the view
         */
        static SubscriptionResponse of(Subscription s, boolean withSecret) {
            return new SubscriptionResponse(s.getId(), s.getCustomerId(), s.getUrl(), s.getEventTypes(),
                    s.isActive(), withSecret ? s.getSecret() : null);
        }
    }

    /**
     * Delivery target returned by the internal lookup.
     *
     * @param id the subscription id
     * @param url the webhook endpoint
     * @param secret the signing secret
     */
    record InternalSubscription(UUID id, String url, String secret) {
    }

    /**
     * Creates a subscription.
     *
     * @param request the validated request body
     * @return the new subscription including its secret, with status 201
     */
    @PostMapping("/subscriptions")
    @ResponseStatus(HttpStatus.CREATED)
    SubscriptionResponse create(@Valid @RequestBody CreateRequest request) {
        return SubscriptionResponse.of(
                service.create(request.customerId(), request.url(), request.eventTypes()), true);
    }

    /**
     * Lists a customer's subscriptions without secrets.
     *
     * @param customerId the owning customer; required and non-blank
     * @return the customer's subscriptions
     */
    @GetMapping("/subscriptions")
    List<SubscriptionResponse> list(@RequestParam @NotBlank String customerId) {
        return service.listByCustomer(customerId).stream()
                .map(s -> SubscriptionResponse.of(s, false))
                .toList();
    }

    /**
     * Returns active subscriptions of a customer that match an event type, with secrets.
     *
     * @param customerId the customer the event belongs to; required and non-blank
     * @param eventType the event type, matched exactly; required and non-blank
     * @return the delivery targets
     */
    @GetMapping("/internal/subscriptions")
    List<InternalSubscription> lookup(@RequestParam @NotBlank String customerId,
            @RequestParam @NotBlank String eventType) {
        return service.findActiveTargets(customerId, eventType).stream()
                .map(s -> new InternalSubscription(s.getId(), s.getUrl(), s.getSecret()))
                .toList();
    }

    /**
     * Deactivates a subscription. Responds with 204, or 404 if the id is unknown.
     *
     * @param id the subscription id
     */
    @DeleteMapping("/subscriptions/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(@PathVariable UUID id) {
        service.deactivate(id);
    }
}
