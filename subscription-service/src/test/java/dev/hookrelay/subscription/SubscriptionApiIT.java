package dev.hookrelay.subscription;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"webhook.api-key=test-key", "webhook.allow-private-urls=true"})
@Import(TestcontainersConfig.class)
class SubscriptionApiIT {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @LocalServerPort
    int port;

    @Autowired
    SubscriptionRepository repository;

    RestClient client;

    @BeforeEach
    void setUp() {
        repository.deleteAll();
        client = RestClient.builder()
                .baseUrl("http://localhost:" + port)
                .defaultStatusHandler(status -> true, (request, response) -> {})
                .build();
    }

    @Test
    void createReturns201WithSecret() {
        ResponseEntity<String> response = create("cust_42", "https://example.com/hook", "transfer.completed");

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        JsonNode body = JSON.readTree(response.getBody());
        assertThat(UUID.fromString(body.get("id").asString())).isNotNull();
        assertThat(body.get("active").asBoolean()).isTrue();
        assertThat(body.get("secret").asString()).matches("whsec_[0-9a-f]{64}");
    }

    @Test
    void listOmitsSecret() {
        create("cust_42", "https://example.com/hook", "transfer.completed");

        ResponseEntity<String> response = list("cust_42");

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(JSON.readTree(response.getBody())).hasSize(1);
        assertThat(response.getBody()).doesNotContain("\"secret\"");
    }

    @Test
    void deleteDeactivates() {
        String id = JSON.readTree(create("cust_42", "https://example.com/hook", "transfer.completed").getBody())
                .get("id").asString();

        ResponseEntity<Void> deleted = client.delete().uri("/subscriptions/{id}", id)
                .header("X-Api-Key", "test-key").retrieve().toBodilessEntity();

        assertThat(deleted.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        JsonNode body = JSON.readTree(list("cust_42").getBody());
        assertThat(body.get(0).get("active").asBoolean()).isFalse();
    }

    @Test
    void rejectsEmptyEventTypes() {
        assertThat(create("cust_42", "https://example.com/hook").getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        String[] tooMany = IntStream.range(0, 21).mapToObj(i -> "type." + i).toArray(String[]::new);
        assertThat(create("cust_42", "https://example.com/hook", tooMany).getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);

        assertThat(create("cust_42", "https://example.com/hook", " ").getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    void internalLookupReturnsOnlyActiveExactMatches() {
        JsonNode match = JSON.readTree(create("cust_42", "https://example.com/a", "transfer.completed").getBody());
        String inactiveId = JSON.readTree(create("cust_42", "https://example.com/b", "transfer.completed").getBody())
                .get("id").asString();
        create("cust_42", "https://example.com/c", "transfer.failed");
        create("cust_7", "https://example.com/d", "transfer.completed");
        client.delete().uri("/subscriptions/{id}", inactiveId)
                .header("X-Api-Key", "test-key").retrieve().toBodilessEntity();

        ResponseEntity<String> response = client.get()
                .uri("/internal/subscriptions?customerId=cust_42&eventType=transfer.completed")
                .header("X-Api-Key", "test-key").retrieve().toEntity(String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode body = JSON.readTree(response.getBody());
        assertThat(body).hasSize(1);
        JsonNode item = body.get(0);
        assertThat(item.get("id")).isEqualTo(match.get("id"));
        assertThat(item.get("url").asString()).isEqualTo("https://example.com/a");
        assertThat(item.get("secret")).isEqualTo(match.get("secret"));
        assertThat(item.propertyNames()).containsExactlyInAnyOrder("id", "url", "secret");
    }

    @Test
    void internalLookupRequiresBothParams() {
        for (String query : new String[] {"eventType=transfer.completed", "customerId=cust_42", "customerId=cust_42&eventType="}) {
            ResponseEntity<Void> response = client.get().uri("/internal/subscriptions?" + query)
                    .header("X-Api-Key", "test-key").retrieve().toBodilessEntity();
            assertThat(response.getStatusCode()).as(query).isEqualTo(HttpStatus.BAD_REQUEST);
        }
    }

    @Test
    void rejectsInvalidUrl() {
        assertThat(create("cust_42", "ftp://localhost/hook", "transfer.completed").getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    void rejectsMissingOrWrongApiKey() {
        ResponseEntity<Void> missing = client.get().uri("/subscriptions?customerId=cust_42")
                .retrieve().toBodilessEntity();
        ResponseEntity<Void> wrong = client.get().uri("/subscriptions?customerId=cust_42")
                .header("X-Api-Key", "nope").retrieve().toBodilessEntity();

        assertThat(missing.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(wrong.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void healthNeedsNoApiKey() {
        ResponseEntity<Void> response = client.get().uri("/actuator/health").retrieve().toBodilessEntity();

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    private ResponseEntity<String> create(String customerId, String url, String... eventTypes) {
        return client.post().uri("/subscriptions")
                .header("X-Api-Key", "test-key")
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("customerId", customerId, "url", url, "eventTypes", eventTypes))
                .retrieve().toEntity(String.class);
    }

    private ResponseEntity<String> list(String customerId) {
        return client.get().uri("/subscriptions?customerId={c}", customerId)
                .header("X-Api-Key", "test-key").retrieve().toEntity(String.class);
    }
}
