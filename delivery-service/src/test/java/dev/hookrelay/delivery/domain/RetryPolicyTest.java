package dev.hookrelay.delivery.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;

class RetryPolicyTest {

    private static final Instant T = Instant.parse("2026-12-20T12:00:00Z");

    private final RetryPolicy policy = new RetryPolicy(List.of(
            Duration.ofSeconds(10), Duration.ofMinutes(1), Duration.ofMinutes(5), Duration.ofMinutes(30),
            Duration.ofHours(2)));

    @Test
    void allowsOneMoreAttemptThanDelays() {
        assertEquals(6, policy.maxAttempts());
    }

    @Test
    void schedulesNextAttemptAfterNthDelay() {
        assertEquals(Optional.of(T.plusSeconds(10)), policy.nextAttemptAt(1, T));
        assertEquals(Optional.of(T.plusSeconds(7200)), policy.nextAttemptAt(5, T));
    }

    @Test
    void givesUpAfterLastAttempt() {
        assertEquals(Optional.empty(), policy.nextAttemptAt(6, T));
    }

    @Test
    void rejectsInvalidDelays() {
        assertThrows(IllegalArgumentException.class, () -> new RetryPolicy(List.of()));
        assertThrows(IllegalArgumentException.class, () -> new RetryPolicy(List.of(Duration.ofSeconds(-1))));
    }
}
