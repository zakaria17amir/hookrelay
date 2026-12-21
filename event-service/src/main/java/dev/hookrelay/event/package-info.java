/**
 * Event service: accepts events from the sender application exactly once per
 * idempotency key and stores them in the {@code events} table, which doubles as
 * the outbox for publishing.
 */
package dev.hookrelay.event;
