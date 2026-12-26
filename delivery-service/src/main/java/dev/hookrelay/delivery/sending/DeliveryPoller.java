package dev.hookrelay.delivery.sending;

import java.time.Instant;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import dev.hookrelay.delivery.domain.Delivery;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Periodically claims due deliveries and sends each one on its own virtual thread.
 */
@Component
public class DeliveryPoller {

    private static final Logger log = LoggerFactory.getLogger(DeliveryPoller.class);
    private static final int BATCH_SIZE = 50;

    private final DeliveryClaimer claimer;
    private final WebhookSender sender;
    private final DeliveryRecorder recorder;
    // shortcut: no per-endpoint concurrency cap, add one when a single customer can have thousands of due deliveries
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

    /**
     * Creates the poller.
     *
     * @param claimer claims due deliveries
     * @param sender sends one delivery
     * @param recorder stores the outcome
     */
    public DeliveryPoller(DeliveryClaimer claimer, WebhookSender sender, DeliveryRecorder recorder) {
        this.claimer = claimer;
        this.sender = sender;
        this.recorder = recorder;
    }

    /**
     * Claims up to 50 due deliveries and starts sending them without waiting for the results.
     *
     * @return the number of deliveries claimed
     */
    @Scheduled(fixedDelayString = "${webhook.poller.interval:1s}", initialDelayString = "${webhook.poller.interval:1s}")
    public int pollOnce() {
        List<Delivery> claimed = claimer.claimDue(Instant.now(), BATCH_SIZE);
        claimed.forEach(delivery -> executor.submit(() -> sendAndRecord(delivery)));
        return claimed.size();
    }

    private void sendAndRecord(Delivery delivery) {
        try {
            AttemptResult result = sender.send(delivery, Instant.now());
            recorder.record(delivery.id(), result, Instant.now());
        } catch (Exception e) {
            log.error("Could not process delivery {}", delivery.id(), e);
        }
    }

    /**
     * Stops the sending threads without waiting for slow endpoints.
     */
    @PreDestroy
    void shutdown() {
        executor.shutdownNow();
    }
}
