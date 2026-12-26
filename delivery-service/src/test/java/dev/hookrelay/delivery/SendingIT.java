package dev.hookrelay.delivery;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.time.Duration;
import java.time.Instant;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.IntStream;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import dev.hookrelay.delivery.domain.Delivery;
import dev.hookrelay.delivery.domain.DeliveryRepository;
import dev.hookrelay.delivery.domain.DeliveryStatus;
import dev.hookrelay.delivery.domain.WebhookSigner;
import dev.hookrelay.delivery.sending.DeliveryAttempt;
import dev.hookrelay.delivery.sending.DeliveryAttemptRepository;
import dev.hookrelay.delivery.sending.DeliveryClaimer;
import dev.hookrelay.delivery.sending.DeliveryPoller;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(properties = {"webhook.api-key=test-key", "webhook.poller.interval=1h",
        "webhook.retry.delays=1s,1s"})
@Import(TestcontainersConfig.class)
class SendingIT {

    private record Received(String path, Map<String, String> headers, byte[] body) {
    }

    private static HttpServer server;
    private static String baseUrl;
    private static final List<Received> received = new CopyOnWriteArrayList<>();

    @Autowired
    DeliveryPoller poller;

    @Autowired
    DeliveryClaimer claimer;

    @Autowired
    DeliveryRepository deliveries;

    @Autowired
    DeliveryAttemptRepository attempts;

    @Autowired
    JsonMapper jsonMapper;

    @BeforeAll
    static void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/ok", exchange -> respond(exchange, 200));
        server.createContext("/fail", exchange -> respond(exchange, 500));
        server.createContext("/hang", exchange -> {
            try {
                Thread.sleep(8_000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            respond(exchange, 200);
        });
        server.createContext("/redirect", exchange -> {
            exchange.getResponseHeaders().add("Location", "/ok");
            respond(exchange, 302);
        });
        server.start();
        baseUrl = "http://localhost:" + server.getAddress().getPort();
    }

    @AfterAll
    static void stopServer() {
        server.stop(0);
    }

    @BeforeEach
    void reset() {
        received.clear();
        attempts.deleteAll();
        deliveries.deleteAll();
    }

    @Test
    void deliversWithSignedRequest() {
        Delivery d = save(baseUrl + "/ok");

        assertThat(poller.pollOnce()).isEqualTo(1);

        awaitStatus(d, DeliveryStatus.DELIVERED);
        assertThat(received).hasSize(1);
        Received request = received.get(0);
        assertThat(request.headers().get("Content-type")).isEqualTo("application/json");
        assertThat(request.headers().get("X-webhook-id")).isEqualTo(d.eventId().toString());
        String timestamp = request.headers().get("X-webhook-timestamp");
        assertThat(Math.abs(Long.parseLong(timestamp) - Instant.now().getEpochSecond())).isLessThan(60);
        assertThat(request.headers().get("X-webhook-signature"))
                .isEqualTo("v1=" + WebhookSigner.sign(d.secret(), Long.parseLong(timestamp), request.body()));
        JsonNode body = jsonMapper.readTree(request.body());
        assertThat(body.propertyNames()).containsExactlyInAnyOrder("id", "type", "createdAt", "data");
        assertThat(body.get("id").asString()).isEqualTo(d.eventId().toString());
        assertThat(body.get("type").asString()).isEqualTo("transfer.completed");
        assertThat(body.get("data")).isEqualTo(jsonMapper.readTree(d.payload()));

        List<DeliveryAttempt> log = attemptsOf(d);
        assertThat(log).hasSize(1);
        assertThat(log.get(0).attemptNumber()).isEqualTo(1);
        assertThat(log.get(0).responseStatus()).isEqualTo(200);
        assertThat(log.get(0).error()).isNull();
    }

    @Test
    void failureSchedulesRetryThenDead() {
        Delivery d = save(baseUrl + "/fail");

        await().atMost(Duration.ofSeconds(20)).pollInterval(Duration.ofMillis(300)).until(() -> {
            poller.pollOnce();
            return deliveries.findById(d.id()).orElseThrow().status() == DeliveryStatus.DEAD;
        });

        assertThat(deliveries.findById(d.id()).orElseThrow().attemptCount()).isEqualTo(3);
        List<DeliveryAttempt> log = attemptsOf(d);
        assertThat(log).hasSize(3);
        assertThat(log).allSatisfy(a -> assertThat(a.responseStatus()).isEqualTo(500));
    }

    @Test
    void redirectIsAFailureAndNotFollowed() {
        Delivery d = save(baseUrl + "/redirect");

        poller.pollOnce();

        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> assertThat(attemptsOf(d)).hasSize(1));
        assertThat(attemptsOf(d).get(0).responseStatus()).isEqualTo(302);
        assertThat(deliveries.findById(d.id()).orElseThrow().status()).isEqualTo(DeliveryStatus.PENDING);
        assertThat(received).noneMatch(r -> r.path().equals("/ok"));
    }

    @Test
    void hangingEndpointDoesNotBlockOthers() {
        Delivery hanging = save(baseUrl + "/hang");
        Delivery fine = save(baseUrl + "/ok");

        poller.pollOnce();

        await().atMost(Duration.ofSeconds(2)).until(
                () -> deliveries.findById(fine.id()).orElseThrow().status() == DeliveryStatus.DELIVERED);
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> assertThat(attemptsOf(hanging)).hasSize(1));
        DeliveryAttempt attempt = attemptsOf(hanging).get(0);
        assertThat(attempt.responseStatus()).isNull();
        assertThat(attempt.error()).isNotNull();
        assertThat(attempt.durationMs()).isBetween(4_500L, 6_500L);
    }

    @Test
    void connectionRefusedIsAFailure() throws IOException {
        int closedPort;
        try (ServerSocket socket = new ServerSocket(0)) {
            closedPort = socket.getLocalPort();
        }
        Delivery d = save("http://localhost:" + closedPort + "/hook");

        poller.pollOnce();

        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> assertThat(attemptsOf(d)).hasSize(1));
        assertThat(attemptsOf(d).get(0).responseStatus()).isNull();
        assertThat(attemptsOf(d).get(0).error()).isNotNull();
        assertThat(deliveries.findById(d.id()).orElseThrow().status()).isEqualTo(DeliveryStatus.PENDING);
    }

    @Test
    void twoClaimersNeverShareADelivery() throws Exception {
        IntStream.range(0, 40).forEach(i -> save(baseUrl + "/ok"));
        Instant now = Instant.now();
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch go = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        List<Future<List<Delivery>>> futures = IntStream.range(0, 2).mapToObj(i -> pool.submit(() -> {
            ready.countDown();
            go.await();
            return claimer.claimDue(now, 50);
        })).toList();
        ready.await();
        go.countDown();

        Set<UUID> first = ids(futures.get(0).get());
        Set<UUID> second = ids(futures.get(1).get());
        pool.shutdown();

        assertThat(Collections.disjoint(first, second)).isTrue();
        Set<UUID> union = new HashSet<>(first);
        union.addAll(second);
        assertThat(union).hasSize(40);
    }

    @Test
    void leasedDeliveryIsNotClaimedAgain() {
        save(baseUrl + "/ok");
        Instant now = Instant.now();

        assertThat(claimer.claimDue(now, 50)).hasSize(1);
        assertThat(claimer.claimDue(now, 50)).isEmpty();
    }

    private Delivery save(String url) {
        JsonNode payload = jsonMapper.readTree("{\"note\":\"näïve ✓\",\"amount\":\"100.00\"}");
        Instant now = Instant.now();
        return deliveries.saveAndFlush(Delivery.pending(UUID.randomUUID(), UUID.randomUUID(), "cust_42",
                "transfer.completed", url, "whsec_" + UUID.randomUUID(), jsonMapper.writeValueAsString(payload), now,
                now));
    }

    private void awaitStatus(Delivery d, DeliveryStatus status) {
        await().atMost(Duration.ofSeconds(10)).until(
                () -> deliveries.findById(d.id()).orElseThrow().status() == status);
    }

    private List<DeliveryAttempt> attemptsOf(Delivery d) {
        return attempts.findByDeliveryIdOrderByAttemptedAtAscAttemptNumberAsc(d.id());
    }

    private static Set<UUID> ids(List<Delivery> claimed) {
        Set<UUID> ids = new HashSet<>();
        claimed.forEach(d -> ids.add(d.id()));
        return ids;
    }

    private static void respond(HttpExchange exchange, int status) throws IOException {
        received.add(new Received(exchange.getRequestURI().getPath(),
                Map.of("Content-type", String.valueOf(exchange.getRequestHeaders().getFirst("Content-Type")),
                        "X-webhook-id", String.valueOf(exchange.getRequestHeaders().getFirst("X-Webhook-Id")),
                        "X-webhook-timestamp",
                        String.valueOf(exchange.getRequestHeaders().getFirst("X-Webhook-Timestamp")),
                        "X-webhook-signature",
                        String.valueOf(exchange.getRequestHeaders().getFirst("X-Webhook-Signature"))),
                exchange.getRequestBody().readAllBytes()));
        exchange.sendResponseHeaders(status, -1);
        exchange.close();
    }
}
