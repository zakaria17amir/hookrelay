/**
 * Consuming side of the delivery service: reads events from Kafka, looks up the subscriptions that want them and
 * stores one delivery per subscription.
 */
package dev.hookrelay.delivery.consuming;
