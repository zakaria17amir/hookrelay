package dev.hookrelay.event.outbox;

import java.time.Instant;
import java.util.List;
import java.util.concurrent.TimeUnit;

import dev.hookrelay.event.Event;
import dev.hookrelay.event.EventRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/**
 * Publishes unpublished events to Kafka, oldest first.
 *
 * A crash between sending and committing {@code published_at} publishes an event twice, which consumers must tolerate.
 */
@Component
public class OutboxRelay {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);

    private final EventRepository repository;
    private final KafkaTemplate<String, String> kafkaTemplate;
    private final JsonMapper jsonMapper;

    /**
     * Creates the relay.
     *
     * @param repository source of unpublished events
     * @param kafkaTemplate producer for the topic
     * @param jsonMapper serializes {@link EventMessage}
     */
    public OutboxRelay(EventRepository repository, KafkaTemplate<String, String> kafkaTemplate,
            JsonMapper jsonMapper) {
        this.repository = repository;
        this.kafkaTemplate = kafkaTemplate;
        this.jsonMapper = jsonMapper;
    }

    /**
     * Publishes up to 100 pending events, waiting for the broker's acknowledgement of each.
     *
     * The batch stops at the first failure. Events already sent stay marked as published; the failed one and the
     * rest are retried on the next run.
     *
     * @return the number of events published
     */
    @Scheduled(fixedDelayString = "${webhook.relay.interval:1s}", initialDelayString = "${webhook.relay.interval:1s}")
    @Transactional
    public int publishPending() {
        List<Event> pending = repository.findPendingBatch();
        int published = 0;
        for (Event event : pending) {
            try {
                String json = jsonMapper.writeValueAsString(EventMessage.from(event));
                kafkaTemplate.send(KafkaTopicConfig.TOPIC, event.getId().toString(), json).get(5, TimeUnit.SECONDS);
                event.markPublished(Instant.now());
                published++;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                log.warn("Interrupted while publishing event {}", event.getId(), e);
                break;
            } catch (Exception e) {
                log.warn("Could not publish event {}, will retry", event.getId(), e);
                break;
            }
        }
        return published;
    }
}
