package dev.hookrelay.delivery.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

class DeliveryTest {

    private static final Instant NOW = Instant.parse("2026-12-20T12:00:00Z");
    private static final Instant LATER = NOW.plusSeconds(3600);

    private final RetryPolicy policy = new RetryPolicy(List.of(
            Duration.ofSeconds(10), Duration.ofMinutes(1), Duration.ofMinutes(5), Duration.ofMinutes(30),
            Duration.ofHours(2)));

    private Delivery pending() {
        return Delivery.pending(UUID.randomUUID(), UUID.randomUUID(), "cust_42", "transfer.completed",
                "https://example.com/hook", "whsec_x", "{}", NOW, NOW);
    }

    private Delivery failed(int times) {
        Delivery d = pending();
        for (int i = 0; i < times; i++) {
            d.recordFailure(policy, NOW);
        }
        return d;
    }

    @Test
    void startsPendingAndDueNow() {
        Delivery d = pending();

        assertEquals(DeliveryStatus.PENDING, d.status());
        assertEquals(0, d.attemptCount());
        assertEquals(NOW, d.nextAttemptAt());
        assertNull(d.deliveredAt());
    }

    @Test
    void leaseMovesNextAttempt() {
        Delivery d = pending();

        d.leaseUntil(LATER);

        assertEquals(LATER, d.nextAttemptAt());
    }

    @Test
    void firstFailureSchedulesRetry() {
        Delivery d = failed(1);

        assertEquals(DeliveryStatus.PENDING, d.status());
        assertEquals(1, d.attemptCount());
        assertEquals(NOW.plusSeconds(10), d.nextAttemptAt());
    }

    @Test
    void sixthFailureIsDead() {
        Delivery d = failed(6);

        assertEquals(DeliveryStatus.DEAD, d.status());
        assertEquals(6, d.attemptCount());
    }

    @Test
    void successDelivers() {
        Delivery d = pending();

        d.recordSuccess(LATER);

        assertEquals(DeliveryStatus.DELIVERED, d.status());
        assertEquals(LATER, d.deliveredAt());
        assertEquals(1, d.attemptCount());
    }

    @Test
    void resendResetsDeadDelivery() {
        Delivery d = failed(6);

        d.resend(LATER);

        assertReset(d);
    }

    @Test
    void resendResetsDeliveredDelivery() {
        Delivery d = pending();
        d.recordSuccess(NOW);

        d.resend(LATER);

        assertReset(d);
    }

    @Test
    void resendOfPendingIsRejected() {
        assertThrows(IllegalStateException.class, () -> pending().resend(LATER));
    }

    private static void assertReset(Delivery d) {
        assertEquals(DeliveryStatus.PENDING, d.status());
        assertEquals(0, d.attemptCount());
        assertEquals(LATER, d.nextAttemptAt());
        assertNull(d.deliveredAt());
    }
}
