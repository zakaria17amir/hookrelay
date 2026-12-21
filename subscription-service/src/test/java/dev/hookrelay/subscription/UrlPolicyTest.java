package dev.hookrelay.subscription;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

class UrlPolicyTest {

    private final UrlPolicy strict = new UrlPolicy(false);
    private final UrlPolicy lenient = new UrlPolicy(true);

    @Test
    void strictRejectsUnsafeUrls() {
        assertThrows(InvalidUrlException.class, () -> strict.validate("http://example.com/hook"));
        assertThrows(InvalidUrlException.class, () -> strict.validate("https://127.0.0.1/hook"));
        assertThrows(InvalidUrlException.class, () -> strict.validate("https://10.0.0.5/hook"));
        assertThrows(InvalidUrlException.class, () -> strict.validate("https://169.254.169.254/x"));
        assertThrows(InvalidUrlException.class, () -> strict.validate("https://0.0.0.0/hook"));
        assertThrows(InvalidUrlException.class, () -> strict.validate("ftp://example.com/x"));
        assertThrows(InvalidUrlException.class, () -> strict.validate("/relative"));
        assertThrows(InvalidUrlException.class, () -> strict.validate("https://e.com/" + "a".repeat(2000)));
    }

    @Test
    void strictAcceptsPublicHttps() {
        assertDoesNotThrow(() -> strict.validate("https://93.184.216.34/hook"));
    }

    @Test
    void lenientAllowsHttpLocalhostButOnlyHttpSchemes() {
        assertDoesNotThrow(() -> lenient.validate("http://localhost:8090/hook/ok"));
        assertThrows(InvalidUrlException.class, () -> lenient.validate("ftp://localhost/x"));
    }
}
