package dev.hookrelay.delivery;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;

import dev.hookrelay.delivery.domain.Delivery;
import dev.hookrelay.delivery.domain.DeliveryRepository;
import dev.hookrelay.delivery.domain.DeliveryStatus;
import dev.hookrelay.delivery.domain.RetryPolicy;
import dev.hookrelay.delivery.sending.DeliveryAttempt;
import dev.hookrelay.delivery.sending.DeliveryAttemptRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"webhook.api-key=test-key", "webhook.poller.interval=1h"})
@Import(TestcontainersConfig.class)
class DeliveryApiIT {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final RetryPolicy ONE_RETRY = new RetryPolicy(List.of(Duration.ofSeconds(1)));

    @LocalServerPort
    int port;

    @Autowired
    DeliveryRepository deliveries;

    @Autowired
    DeliveryAttemptRepository attempts;

    RestClient client;

    @BeforeEach
    void setUp() {
        attempts.deleteAll();
        deliveries.deleteAll();
        client = RestClient.builder()
                .baseUrl("http://localhost:" + port)
                .defaultStatusHandler(status -> true, (request, response) -> {})
                .build();
    }

    @Test
    void listFiltersAndPages() {
        Instant base = Instant.now();
        List<Delivery> saved = new ArrayList<>();
        for (int i = 0; i < 25; i++) {
            saved.add(save("cust_a", base.minusSeconds(25 - i)));
        }

        ResponseEntity<String> first = get("/deliveries");
        assertThat(first.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode page = JSON.readTree(first.getBody());
        assertThat(page).hasSize(20);
        assertThat(page.get(0).get("id").asString()).isEqualTo(saved.get(24).id().toString());
        assertThat(page.get(19).get("id").asString()).isEqualTo(saved.get(5).id().toString());
        assertThat(first.getBody()).doesNotContain("\"secret\"").doesNotContain("\"payload\"");

        assertThat(JSON.readTree(get("/deliveries?page=1").getBody())).hasSize(5);

        assertThat(JSON.readTree(get("/deliveries?eventId=" + saved.get(3).eventId()).getBody())).hasSize(1);

        save("cust_b", base);
        JsonNode byCustomer = JSON.readTree(get("/deliveries?customerId=cust_b").getBody());
        assertThat(byCustomer).hasSize(1);
        assertThat(byCustomer.get(0).get("customerId").asString()).isEqualTo("cust_b");

        Delivery done = saved.get(0);
        done.recordSuccess(base);
        deliveries.saveAndFlush(done);
        JsonNode delivered = JSON.readTree(get("/deliveries?status=DELIVERED").getBody());
        assertThat(delivered).hasSize(1);
        assertThat(delivered.get(0).get("id").asString()).isEqualTo(done.id().toString());

        IntStream.range(0, 79).forEach(i -> save("cust_a", base.minusSeconds(100)));
        assertThat(JSON.readTree(get("/deliveries?size=500").getBody())).hasSize(100);
    }

    @Test
    void detailShowsAttemptsOldestFirstAndNoSecret() {
        Delivery d = save("cust_a", Instant.now());
        Instant t = Instant.now().minusSeconds(60);
        attempts.save(new DeliveryAttempt(d.id(), 2, t.plusSeconds(10), 500, null, 12));
        attempts.save(new DeliveryAttempt(d.id(), 1, t, null, "connect refused", 7));

        ResponseEntity<String> response = get("/deliveries/" + d.id());

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode body = JSON.readTree(response.getBody());
        assertThat(body.get("attempts")).hasSize(2);
        assertThat(body.get("attempts").get(0).get("attemptNumber").asInt()).isEqualTo(1);
        assertThat(body.get("attempts").get(0).get("error").asString()).isEqualTo("connect refused");
        assertThat(body.get("attempts").get(1).get("attemptNumber").asInt()).isEqualTo(2);
        assertThat(body.get("attempts").get(1).get("responseStatus").asInt()).isEqualTo(500);
        assertThat(response.getBody()).doesNotContain("\"secret\"").doesNotContain("\"payload\"")
                .doesNotContain(d.secret());
    }

    @Test
    void resendDeadDelivery() {
        Delivery d = save("cust_a", Instant.now());
        d.recordFailure(ONE_RETRY, Instant.now());
        d.recordFailure(ONE_RETRY, Instant.now());
        deliveries.saveAndFlush(d);
        assertThat(d.status()).isEqualTo(DeliveryStatus.DEAD);
        attempts.save(new DeliveryAttempt(d.id(), 1, Instant.now(), 500, null, 5));
        attempts.save(new DeliveryAttempt(d.id(), 2, Instant.now(), 500, null, 5));

        ResponseEntity<String> response = post("/deliveries/" + d.id() + "/resend");

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        Delivery reloaded = deliveries.findById(d.id()).orElseThrow();
        assertThat(reloaded.status()).isEqualTo(DeliveryStatus.PENDING);
        assertThat(reloaded.attemptCount()).isZero();
        assertThat(attempts.findByDeliveryIdOrderByAttemptedAtAscAttemptNumberAsc(d.id())).hasSize(2);
    }

    @Test
    void resendDeliveredDelivery() {
        Delivery d = save("cust_a", Instant.now());
        d.recordSuccess(Instant.now());
        deliveries.saveAndFlush(d);

        ResponseEntity<String> response = post("/deliveries/" + d.id() + "/resend");

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        Delivery reloaded = deliveries.findById(d.id()).orElseThrow();
        assertThat(reloaded.status()).isEqualTo(DeliveryStatus.PENDING);
        assertThat(reloaded.attemptCount()).isZero();
        assertThat(reloaded.deliveredAt()).isNull();
    }

    @Test
    void resendPendingIs409() {
        Delivery d = save("cust_a", Instant.now());

        assertThat(post("/deliveries/" + d.id() + "/resend").getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
    }

    @Test
    void unknownIdIs404() {
        UUID id = UUID.randomUUID();

        assertThat(get("/deliveries/" + id).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(post("/deliveries/" + id + "/resend").getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    void requiresApiKey() {
        ResponseEntity<Void> missing = client.get().uri("/deliveries").retrieve().toBodilessEntity();
        ResponseEntity<Void> wrong = client.get().uri("/deliveries").header("X-Api-Key", "nope")
                .retrieve().toBodilessEntity();
        ResponseEntity<Void> health = client.get().uri("/actuator/health").retrieve().toBodilessEntity();

        assertThat(missing.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(wrong.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(health.getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    private Delivery save(String customerId, Instant now) {
        return deliveries.saveAndFlush(Delivery.pending(UUID.randomUUID(), UUID.randomUUID(), customerId,
                "transfer.completed", "https://example.com/hook", "whsec_" + UUID.randomUUID(), "{\"a\":1}", now,
                now));
    }

    private ResponseEntity<String> get(String uri) {
        return client.get().uri(uri).header("X-Api-Key", "test-key").retrieve().toEntity(String.class);
    }

    private ResponseEntity<String> post(String uri) {
        return client.post().uri(uri).header("X-Api-Key", "test-key").retrieve().toEntity(String.class);
    }
}
