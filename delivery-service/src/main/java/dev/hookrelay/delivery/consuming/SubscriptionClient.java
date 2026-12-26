package dev.hookrelay.delivery.consuming;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.List;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/**
 * Asks the subscription service which subscriptions want an event.
 */
@Component
public class SubscriptionClient {

    private final RestClient restClient;

    /**
     * Creates the client.
     *
     * @param baseUrl the subscription service's base URL
     * @param apiKey the key sent as {@code X-Api-Key}
     */
    public SubscriptionClient(@Value("${webhook.subscription-service.url}") String baseUrl,
            @Value("${webhook.api-key:}") String apiKey) {
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build());
        requestFactory.setReadTimeout(Duration.ofSeconds(5));
        this.restClient = RestClient.builder()
                .baseUrl(baseUrl)
                .defaultHeader("X-Api-Key", apiKey)
                .requestFactory(requestFactory)
                .build();
    }

    /**
     * Finds the active subscriptions of a customer for an event type.
     *
     * @param customerId the customer the event belongs to
     * @param eventType the event type
     * @return the matching targets, possibly empty
     * @throws org.springframework.web.client.RestClientException if the subscription service cannot be reached or
     *         answers with an error
     */
    public List<SubscriptionTarget> findMatching(String customerId, String eventType) {
        List<SubscriptionTarget> targets = restClient.get()
                .uri("/internal/subscriptions?customerId={customerId}&eventType={eventType}", customerId, eventType)
                .retrieve()
                .body(new ParameterizedTypeReference<List<SubscriptionTarget>>() {
                });
        return targets == null ? List.of() : targets;
    }
}
