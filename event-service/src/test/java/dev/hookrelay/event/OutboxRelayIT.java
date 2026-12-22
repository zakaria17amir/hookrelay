package dev.hookrelay.event;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import dev.hookrelay.event.outbox.KafkaTopicConfig;
import dev.hookrelay.event.outbox.OutboxRelay;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.kafka.KafkaContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(properties = {"webhook.api-key=test-key", "webhook.relay.interval=1h"})
@Import(TestcontainersConfig.class)
class OutboxRelayIT {

    @Autowired
    OutboxRelay relay;

    @Autowired
    EventRepository repository;

    @Autowired
    JsonMapper jsonMapper;

    @Autowired
    TransactionTemplate transactionTemplate;

    @Autowired
    KafkaContainer kafka;

    @BeforeEach
    void setUp() {
        repository.deleteAll();
    }

    @Test
    void publishesPendingOldestFirst() throws Exception {
        List<Event> saved = saveEvents(3);

        assertThat(relay.publishPending()).isEqualTo(3);

        List<Event> reloaded = saved.stream().map(e -> repository.findById(e.getId()).orElseThrow()).toList();
        assertThat(reloaded).allSatisfy(e -> assertThat(e.isPublished()).isTrue());
        assertThat(reloaded).extracting(Event::getPublishedAt).isSorted();

        Map<String, String> records = consume(
                saved.stream().map(e -> e.getId().toString()).collect(Collectors.toSet()));
        assertThat(records.keySet()).containsExactlyInAnyOrderElementsOf(
                saved.stream().map(e -> e.getId().toString()).toList());
        for (Event e : reloaded) {
            JsonNode json = jsonMapper.readTree(records.get(e.getId().toString()));
            assertThat(json.propertyNames()).containsExactlyInAnyOrder("id", "type", "customerId", "payload",
                    "createdAt");
            assertThat(json.get("id").asString()).isEqualTo(e.getId().toString());
            assertThat(json.get("type").asString()).isEqualTo(e.getType());
            assertThat(json.get("customerId").asString()).isEqualTo(e.getCustomerId());
            assertThat(json.get("payload")).isEqualTo(e.getPayload());
            assertThat(Instant.parse(json.get("createdAt").asString())).isEqualTo(e.getCreatedAt());
        }
    }

    @Test
    void secondRunPublishesNothing() {
        saveEvents(1);

        assertThat(relay.publishPending()).isEqualTo(1);
        assertThat(relay.publishPending()).isZero();
    }

    @Test
    void kafkaDownLeavesEventUnpublished() {
        Event event = saveEvents(1).get(0);
        DefaultKafkaProducerFactory<String, String> brokenFactory = new DefaultKafkaProducerFactory<>(Map.of(
                ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, "localhost:1",
                ProducerConfig.MAX_BLOCK_MS_CONFIG, 500,
                ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class,
                ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class));
        try {
            OutboxRelay broken = new OutboxRelay(repository, new KafkaTemplate<>(brokenFactory), jsonMapper);

            Integer published = transactionTemplate.execute(status -> broken.publishPending());

            assertThat(published).isZero();
        } finally {
            brokenFactory.destroy();
        }
        assertThat(repository.findById(event.getId()).orElseThrow().isPublished()).isFalse();

        assertThat(relay.publishPending()).isEqualTo(1);
        assertThat(repository.findById(event.getId()).orElseThrow().isPublished()).isTrue();
    }

    @Test
    void batchIsAtMost100() {
        List<Event> saved = saveEvents(150);

        assertThat(relay.publishPending()).isEqualTo(100);
        assertThat(saved.subList(0, 100)).allSatisfy(e -> assertThat(isPublished(e)).isTrue());
        assertThat(saved.subList(100, 150)).allSatisfy(e -> assertThat(isPublished(e)).isFalse());
        assertThat(relay.publishPending()).isEqualTo(50);
        assertThat(relay.publishPending()).isZero();
        assertThat(repository.findAll()).hasSize(150).allSatisfy(e -> assertThat(e.isPublished()).isTrue());
    }

    private boolean isPublished(Event event) {
        return repository.findById(event.getId()).orElseThrow().isPublished();
    }

    private List<Event> saveEvents(int count) {
        JsonNode payload = jsonMapper.readTree("{\"n\":1}");
        return IntStream.range(0, count)
                .mapToObj(i -> repository.saveAndFlush(
                        new Event("key-" + UUID.randomUUID(), "transfer.completed", "cust_42", payload)))
                .peek(e -> pause())
                .toList();
    }

    private static void pause() {
        try {
            Thread.sleep(5);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private Map<String, String> consume(Set<String> expectedKeys) {
        Map<String, Object> config = new HashMap<>();
        config.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, kafka.getBootstrapServers());
        config.put(ConsumerConfig.GROUP_ID_CONFIG, "test-" + UUID.randomUUID());
        config.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        config.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        config.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        Map<String, String> received = new HashMap<>();
        try (KafkaConsumer<String, String> consumer = new KafkaConsumer<>(config)) {
            consumer.subscribe(List.of(KafkaTopicConfig.TOPIC));
            long deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
            while (received.size() < expectedKeys.size() && System.nanoTime() < deadline) {
                for (ConsumerRecord<String, String> r : consumer.poll(Duration.ofMillis(500))) {
                    if (expectedKeys.contains(r.key())) {
                        received.put(r.key(), r.value());
                    }
                }
            }
        }
        return received;
    }
}
