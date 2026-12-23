package dev.hookrelay.delivery.domain;

import static java.nio.charset.StandardCharsets.ISO_8859_1;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import org.junit.jupiter.api.Test;

class WebhookSignerTest {

    @Test
    void matchesReferenceVector() {
        assertEquals("6add9406a60776b9a452b1dfd4c60cfc5b1e747e23fa737a7669cece0ab53562",
                WebhookSigner.sign("whsec_test", 1766217600L, "{\"id\":\"evt_1\"}".getBytes(UTF_8)));
    }

    @Test
    void signsRawBodyBytes() {
        assertNotEquals(WebhookSigner.sign("whsec_test", 1766217600L, "é".getBytes(UTF_8)),
                WebhookSigner.sign("whsec_test", 1766217600L, "é".getBytes(ISO_8859_1)));
    }
}
