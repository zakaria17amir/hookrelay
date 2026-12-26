package dev.hookrelay.delivery.sending;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import dev.hookrelay.delivery.domain.Delivery;
import dev.hookrelay.delivery.domain.WebhookSigner;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Sends a delivery to its customer URL as a signed HTTP request.
 */
@Component
public class WebhookSender {

    private static final int MAX_ERROR_LENGTH = 500;

    private record Envelope(UUID id, String type, Instant createdAt, JsonNode data) {
    }

    private final HttpClient client = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(2))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();

    private final JsonMapper jsonMapper;

    /**
     * Creates the sender.
     *
     * @param jsonMapper builds the request body
     */
    public WebhookSender(JsonMapper jsonMapper) {
        this.jsonMapper = jsonMapper;
    }

    /**
     * Sends the delivery once. Any failure, including a timeout, is returned as a result and never thrown.
     *
     * Redirects are not followed, so a 3xx answer counts as a failure.
     *
     * @param delivery the delivery to send
     * @param now the request time, used for the signed timestamp
     * @return the outcome of the attempt
     */
    public AttemptResult send(Delivery delivery, Instant now) {
        long startNanos = System.nanoTime();
        try {
            byte[] body = jsonMapper.writeValueAsBytes(new Envelope(delivery.eventId(), delivery.eventType(),
                    delivery.eventCreatedAt(), jsonMapper.readTree(delivery.payload())));
            long timestamp = now.getEpochSecond();
            HttpRequest request = HttpRequest.newBuilder(URI.create(delivery.url()))
                    .timeout(Duration.ofSeconds(5))
                    .header("Content-Type", "application/json")
                    .header("X-Webhook-Id", delivery.eventId().toString())
                    .header("X-Webhook-Timestamp", Long.toString(timestamp))
                    .header("X-Webhook-Signature", "v1=" + WebhookSigner.sign(delivery.secret(), timestamp, body))
                    .POST(HttpRequest.BodyPublishers.ofByteArray(body))
                    .build();
            HttpResponse<Void> response = client.send(request, HttpResponse.BodyHandlers.discarding());
            return new AttemptResult(response.statusCode(), null, elapsedMillis(startNanos));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return failure(e, startNanos);
        } catch (Exception e) {
            return failure(e, startNanos);
        }
    }

    private static AttemptResult failure(Exception e, long startNanos) {
        String message = e.getClass().getSimpleName() + (e.getMessage() == null ? "" : ": " + e.getMessage());
        String error = message.length() > MAX_ERROR_LENGTH ? message.substring(0, MAX_ERROR_LENGTH) : message;
        return new AttemptResult(null, error, elapsedMillis(startNanos));
    }

    private static long elapsedMillis(long startNanos) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);
    }
}
