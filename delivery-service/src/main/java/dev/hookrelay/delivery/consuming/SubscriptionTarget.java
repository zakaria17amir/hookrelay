package dev.hookrelay.delivery.consuming;

import java.util.UUID;

/**
 * A subscription that should receive an event.
 *
 * @param id the subscription id
 * @param url the webhook endpoint
 * @param secret the signing secret
 */
public record SubscriptionTarget(UUID id, String url, String secret) {
}
