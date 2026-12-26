package dev.hookrelay.delivery;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import com.sun.net.httpserver.HttpServer;
import dev.hookrelay.delivery.consuming.EventMessage;
import dev.hookrelay.delivery.domain.Delivery;
import dev.hookrelay.delivery.domain.DeliveryRepository;
import dev.hookrelay.delivery.domain.DeliveryStatus;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(properties = {"webhook.api-key=test-key", "webhook.poller.interval=1h"})
@Import(TestcontainersConfig.class)
class FanoutIT {

    private static final String TOPIC = "webhook.events";

    private static HttpServer stub;
    private static final Map<String, List<Map<String, String>>> targetsByCustomer = new ConcurrentHashMap<>();
    private static final List<Map<String, String>> requests = new CopyOnWriteArrayList<>();
    private static final AtomicInteger unavailableResponses = new AtomicInteger();
    private static volatile long unavailableUntilMillis;

    @Autowired
    KafkaTemplate<String, String> kafka;

    @Autowired
    DeliveryRepository repository;

    @Autowired
    JsonMapper jsonMapper;

    static void startStub() throws IOException {
        stub = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        stub.createContext("/internal/subscriptions", exchange -> {
            String query = exchange.getRequestURI().getRawQuery();
            requests.add(Map.of("apiKey", String.valueOf(exchange.getRequestHeaders().getFirst("X-Api-Key")),
                    "query", query));
            int status = 200;
            String body;
            if (System.currentTimeMillis() < unavailableUntilMillis) {
                unavailableResponses.incrementAndGet();
                status = 503;
                body = "";
            } else {
                String customer = query.replaceAll(".*customerId=([^&]*).*", "$1");
                List<Map<String, String>> targets = targetsByCustomer.getOrDefault(customer, List.of());
                body = JsonMapper.builder().build().writeValueAsString(targets);
            }
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
            if (bytes.length > 0) {
                exchange.getResponseBody().write(bytes);
            }
            exchange.close();
        });
        stub.start();
    }

    @AfterAll
    static void stopStub() {
        stub.stop(0);
        stub = null;
    }

    @DynamicPropertySource
    static void stubUrl(DynamicPropertyRegistry registry) throws IOException {
        if (stub == null) {
            startStub();
        }
        registry.add("webhook.subscription-service.url", () -> "http://localhost:" + stub.getAddress().getPort());
    }

    @BeforeEach
    void reset() {
        targetsByCustomer.clear();
        requests.clear();
        unavailableResponses.set(0);
        unavailableUntilMillis = 0;
        repository.deleteAll();
    }

    @Test
    void createsOneDeliveryPerSubscription() {
        String customer = uniqueCustomer();
        Map<String, String> a = target("https://a.example.com/hook", "whsec_a");
        Map<String, String> b = target("https://b.example.com/hook", "whsec_b");
        targetsByCustomer.put(customer, List.of(a, b));
        EventMessage event = event(customer, "transfer.completed");

        send(event.id().toString(), toJson(event));

        awaitRows(event.id(), 2);
        List<Delivery> rows = repository.findByEventId(event.id());
        assertThat(rows).extracting(Delivery::url).containsExactlyInAnyOrder(a.get("url"), b.get("url"));
        assertThat(rows).extracting(Delivery::secret).containsExactlyInAnyOrder("whsec_a", "whsec_b");
        assertThat(rows).allSatisfy(d -> {
            assertThat(d.status()).isEqualTo(DeliveryStatus.PENDING);
            assertThat(d.attemptCount()).isZero();
            assertThat(d.eventType()).isEqualTo("transfer.completed");
            assertThat(d.customerId()).isEqualTo(customer);
            assertThat(d.eventCreatedAt()).isEqualTo(event.createdAt());
            assertThat(jsonMapper.readTree(d.payload())).isEqualTo(event.payload());
        });
        assertThat(rows.get(0).payload()).contains("näïve ✓");
    }

    @Test
    void duplicateMessageCreatesNothing() {
        String customer = uniqueCustomer();
        targetsByCustomer.put(customer,
                List.of(target("https://a.example.com/hook", "whsec_a"), target("https://b.example.com/hook", "whsec_b")));
        EventMessage event = event(customer, "transfer.completed");
        EventMessage sentinel = event(customer, "transfer.completed");
        String key = "dup-" + UUID.randomUUID();

        send(key, toJson(event));
        send(key, toJson(event));
        send(key, toJson(sentinel));

        awaitRows(sentinel.id(), 2);
        assertThat(repository.findByEventId(event.id())).hasSize(2);
    }

    @Test
    void noSubscriptionsCreatesNothing() {
        String emptyCustomer = uniqueCustomer();
        String customer = uniqueCustomer();
        targetsByCustomer.put(customer, List.of(target("https://a.example.com/hook", "whsec_a")));
        EventMessage first = event(emptyCustomer, "transfer.completed");
        EventMessage second = event(customer, "transfer.completed");
        String key = "empty-" + UUID.randomUUID();

        send(key, toJson(first));
        send(key, toJson(second));

        awaitRows(second.id(), 1);
        assertThat(repository.findByEventId(first.id())).isEmpty();
    }

    @Test
    void waitsWhileSubscriptionServiceIsDown() {
        String customer = uniqueCustomer();
        targetsByCustomer.put(customer, List.of(target("https://a.example.com/hook", "whsec_a")));
        EventMessage event = event(customer, "transfer.completed");
        unavailableUntilMillis = System.currentTimeMillis() + 5_000;

        send(event.id().toString(), toJson(event));

        await().atMost(Duration.ofSeconds(20)).untilAsserted(
                () -> assertThat(repository.findByEventId(event.id())).hasSize(1));
        assertThat(unavailableResponses.get()).isGreaterThanOrEqualTo(2);
    }

    @Test
    void skipsUnparseableMessage() {
        String customer = uniqueCustomer();
        targetsByCustomer.put(customer, List.of(target("https://a.example.com/hook", "whsec_a")));
        EventMessage event = event(customer, "transfer.completed");
        String key = "poison-" + UUID.randomUUID();

        send(key, "not json");
        send(key, "{}");
        send(key, toJson(event));

        awaitRows(event.id(), 1);
    }

    @Test
    void sendsApiKeyToSubscriptionService() {
        String customer = uniqueCustomer();
        targetsByCustomer.put(customer, List.of(target("https://a.example.com/hook", "whsec_a")));
        EventMessage event = event(customer, "transfer.completed");

        send(event.id().toString(), toJson(event));

        awaitRows(event.id(), 1);
        assertThat(requests).isNotEmpty().allSatisfy(r -> {
            assertThat(r.get("apiKey")).isEqualTo("test-key");
            assertThat(r.get("query")).contains("customerId=" + customer).contains("eventType=transfer.completed");
        });
    }

    private void awaitRows(UUID eventId, int expected) {
        await().atMost(Duration.ofSeconds(20)).untilAsserted(
                () -> assertThat(repository.findByEventId(eventId)).hasSize(expected));
    }

    private void send(String key, String value) {
        kafka.send(TOPIC, key, value);
        kafka.flush();
    }

    private String toJson(EventMessage event) {
        return jsonMapper.writeValueAsString(event);
    }

    private EventMessage event(String customer, String type) {
        JsonNode payload = jsonMapper.readTree("{\"note\":\"näïve ✓\",\"amount\":\"100.00\"}");
        return new EventMessage(UUID.randomUUID(), type, customer, payload, Instant.now().truncatedTo(ChronoUnit.MICROS));
    }

    private static Map<String, String> target(String url, String secret) {
        return Map.of("id", UUID.randomUUID().toString(), "url", url, "secret", secret);
    }

    private static String uniqueCustomer() {
        return "cust_" + UUID.randomUUID();
    }
}
