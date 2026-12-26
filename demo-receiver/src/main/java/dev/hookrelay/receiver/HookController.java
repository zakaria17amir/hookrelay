package dev.hookrelay.receiver;

import static java.nio.charset.StandardCharsets.UTF_8;

import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.HexFormat;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/**
 * The webhook endpoints a customer would run. Both verify the signature the delivery service sends.
 */
@RestController
public class HookController {

    private static final Logger log = LoggerFactory.getLogger(HookController.class);

    private final ReceiverState state;

    /**
     * Creates the controller.
     *
     * @param state the demo state
     */
    public HookController(ReceiverState state) {
        this.state = state;
    }

    /**
     * Accepts a webhook if its signature is valid.
     *
     * @param body the raw request body
     * @param eventId the {@code X-Webhook-Id} header
     * @param timestamp the {@code X-Webhook-Timestamp} header
     * @param signature the {@code X-Webhook-Signature} header
     * @return 200 for a valid signature, 401 otherwise
     */
    @PostMapping("/hook/ok")
    public ResponseEntity<Void> ok(@RequestBody byte[] body,
            @RequestHeader(value = "X-Webhook-Id", required = false) String eventId,
            @RequestHeader(value = "X-Webhook-Timestamp", required = false) String timestamp,
            @RequestHeader(value = "X-Webhook-Signature", required = false) String signature) {
        return verified("ok", body, eventId, timestamp, signature);
    }

    /**
     * Answers 500 while the failure switch is on, otherwise behaves like {@link #ok}.
     *
     * @param body the raw request body
     * @param eventId the {@code X-Webhook-Id} header
     * @param timestamp the {@code X-Webhook-Timestamp} header
     * @param signature the {@code X-Webhook-Signature} header
     * @return 500 while failing, else 200 for a valid signature or 401
     */
    @PostMapping("/hook/flaky")
    public ResponseEntity<Void> flaky(@RequestBody byte[] body,
            @RequestHeader(value = "X-Webhook-Id", required = false) String eventId,
            @RequestHeader(value = "X-Webhook-Timestamp", required = false) String timestamp,
            @RequestHeader(value = "X-Webhook-Signature", required = false) String signature) {
        if (state.isFailing()) {
            log.info("flaky hook failing on purpose for event {}", eventId);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).build();
        }
        return verified("flaky", body, eventId, timestamp, signature);
    }

    private ResponseEntity<Void> verified(String target, byte[] body, String eventId, String timestamp,
            String signature) {
        String secret = state.secret(target).orElse(null);
        if (secret == null || signature == null || !isValid(secret, timestamp, body, signature)) {
            log.warn("{} hook rejected event {}: missing secret or bad signature", target, eventId);
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        log.info("{} hook accepted event {}", target, eventId);
        return ResponseEntity.ok().build();
    }

    private static boolean isValid(String secret, String timestamp, byte[] body, String signature) {
        try {
            long seconds = Long.parseLong(timestamp);
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(UTF_8), "HmacSHA256"));
            mac.update((seconds + ".").getBytes(UTF_8));
            String expected = "v1=" + HexFormat.of().formatHex(mac.doFinal(body));
            return MessageDigest.isEqual(expected.getBytes(UTF_8), signature.getBytes(UTF_8));
        } catch (NumberFormatException e) {
            return false;
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
