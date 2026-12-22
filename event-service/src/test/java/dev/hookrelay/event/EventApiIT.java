package dev.hookrelay.event;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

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

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {"webhook.api-key=test-key", "webhook.relay.interval=1h"})
@Import(TestcontainersConfig.class)
class EventApiIT {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String VALID = """
            {"type":"transfer.completed","customerId":"cust_42","payload":{"note":"näïve ✓"}}""";

    @LocalServerPort
    int port;

    @Autowired
    EventRepository repository;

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
    void acceptsNewEvent() {
        ResponseEntity<String> response = post("key-1", VALID);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
        String id = UUID.fromString(JSON.readTree(response.getBody()).get("id").asString()).toString();

        ResponseEntity<String> got = client.get().uri("/events/{id}", id)
                .header("X-Api-Key", "test-key").retrieve().toEntity(String.class);
        assertThat(got.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode body = JSON.readTree(got.getBody());
        assertThat(body.get("id").asString()).isEqualTo(id);
        assertThat(body.get("type").asString()).isEqualTo("transfer.completed");
        assertThat(body.get("customerId").asString()).isEqualTo("cust_42");
        assertThat(body.get("createdAt").isNull()).isFalse();
        assertThat(body.get("published").asBoolean()).isFalse();
        assertThat(body.get("payload").get("note").asString()).isEqualTo("näïve ✓");
    }

    @Test
    void sameKeyReturnsOriginal() {
        ResponseEntity<String> first = post("key-1", VALID);
        ResponseEntity<String> second = post("key-1",
                """
                {"type":"other","customerId":"cust_7","payload":{"a":1}}""");

        assertThat(second.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(JSON.readTree(second.getBody()).get("id")).isEqualTo(JSON.readTree(first.getBody()).get("id"));
        assertThat(repository.count()).isEqualTo(1);
    }

    @Test
    void concurrentSameKeyStoresOne() throws Exception {
        int threads = 8;
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch go = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        List<Future<ResponseEntity<String>>> futures = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            futures.add(pool.submit(() -> {
                ready.countDown();
                go.await();
                return post("same-key", VALID);
            }));
        }
        ready.await();
        go.countDown();

        List<ResponseEntity<String>> responses = new ArrayList<>();
        for (Future<ResponseEntity<String>> f : futures) {
            responses.add(f.get());
        }
        pool.shutdown();

        assertThat(responses.stream().map(r -> JSON.readTree(r.getBody()).get("id").asString()).distinct()).hasSize(1);
        assertThat(responses.stream().filter(r -> r.getStatusCode() == HttpStatus.ACCEPTED)).hasSize(1);
        assertThat(responses.stream().filter(r -> r.getStatusCode() == HttpStatus.OK)).hasSize(threads - 1);
        assertThat(repository.count()).isEqualTo(1);
    }

    @Test
    void validates() {
        assertThat(post(null, VALID).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(post(" ", VALID).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(post("k".repeat(256), VALID).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(post("k", body(" ", "cust_42", "{}")).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(post("k", body("t", "c".repeat(101), "{}")).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(post("k", body("t", "c", "[1,2]")).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(post("k", body("t", "c", "null")).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(post("k", body("t", "c", "{\"big\":\"" + "x".repeat(65_536) + "\"}")).getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(repository.count()).isZero();
    }

    @Test
    void unknownIdIs404() {
        ResponseEntity<Void> response = client.get().uri("/events/{id}", UUID.randomUUID())
                .header("X-Api-Key", "test-key").retrieve().toBodilessEntity();

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    void requiresApiKey() {
        ResponseEntity<Void> missing = client.get().uri("/events/{id}", UUID.randomUUID())
                .retrieve().toBodilessEntity();
        ResponseEntity<Void> wrong = client.get().uri("/events/{id}", UUID.randomUUID())
                .header("X-Api-Key", "nope").retrieve().toBodilessEntity();
        ResponseEntity<Void> health = client.get().uri("/actuator/health").retrieve().toBodilessEntity();

        assertThat(missing.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(wrong.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(health.getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    private static String body(String type, String customerId, String payloadJson) {
        return "{\"type\":\"" + type + "\",\"customerId\":\"" + customerId + "\",\"payload\":" + payloadJson + "}";
    }

    private ResponseEntity<String> post(String idempotencyKey, String body) {
        RestClient.RequestBodySpec spec = client.post().uri("/events")
                .header("X-Api-Key", "test-key")
                .contentType(MediaType.APPLICATION_JSON);
        if (idempotencyKey != null) {
            spec = spec.header("Idempotency-Key", idempotencyKey);
        }
        return spec.body(body).retrieve().toEntity(String.class);
    }
}
