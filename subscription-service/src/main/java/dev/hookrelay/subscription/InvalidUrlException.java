package dev.hookrelay.subscription;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/**
 * Thrown when a webhook URL violates the {@link UrlPolicy}; results in HTTP 400.
 */
@ResponseStatus(HttpStatus.BAD_REQUEST)
class InvalidUrlException extends RuntimeException {

    InvalidUrlException(String message) {
        super(message);
    }
}
