package dev.hookrelay.subscription;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

@ResponseStatus(HttpStatus.BAD_REQUEST)
class InvalidUrlException extends RuntimeException {

    InvalidUrlException(String message) {
        super(message);
    }
}
