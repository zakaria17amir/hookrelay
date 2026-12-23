package dev.hookrelay.delivery.domain;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Decides when a failed delivery is tried again.
 *
 * After failed attempt <em>n</em> the next attempt is due after the <em>n</em>-th delay. The number of attempts is
 * always the number of delays plus one.
 */
@ConfigurationProperties("webhook.retry")
public class RetryPolicy {

    private final List<Duration> delays;

    /**
     * Creates a policy.
     *
     * @param delays the wait after each failed attempt, in order; must not be empty, contain {@code null} or be negative
     * @throws IllegalArgumentException if {@code delays} is invalid
     */
    public RetryPolicy(List<Duration> delays) {
        if (delays == null || delays.isEmpty() || delays.stream().anyMatch(d -> d == null || d.isNegative())) {
            throw new IllegalArgumentException("delays must be a non-empty list of non-negative durations");
        }
        this.delays = List.copyOf(delays);
    }

    /**
     * Returns the maximum number of attempts.
     *
     * @return the number of delays plus one
     */
    public int maxAttempts() {
        return delays.size() + 1;
    }

    /**
     * Computes when to try again after a failure.
     *
     * @param failedAttempts how many attempts have failed so far, at least 1
     * @param now the time of the latest failure
     * @return the next attempt time, or empty when no attempts are left
     * @throws IllegalArgumentException if {@code failedAttempts} is less than 1
     */
    public Optional<Instant> nextAttemptAt(int failedAttempts, Instant now) {
        if (failedAttempts < 1) {
            throw new IllegalArgumentException("failedAttempts must be at least 1");
        }
        if (failedAttempts >= maxAttempts()) {
            return Optional.empty();
        }
        return Optional.of(now.plus(delays.get(failedAttempts - 1)));
    }

    /**
     * Returns the configured delays.
     *
     * @return the unmodifiable list of delays
     */
    public List<Duration> delays() {
        return delays;
    }
}
