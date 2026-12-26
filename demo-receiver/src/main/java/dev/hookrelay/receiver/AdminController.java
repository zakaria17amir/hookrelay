package dev.hookrelay.receiver;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * Endpoints the demo script uses to configure the receiver.
 */
@RestController
public class AdminController {

    private final ReceiverState state;

    /**
     * Creates the controller.
     *
     * @param state the demo state
     */
    public AdminController(ReceiverState state) {
        this.state = state;
    }

    /**
     * Registers the signing secret of a hook.
     *
     * @param target {@code ok} or {@code flaky}
     * @param secret the secret as plain text; surrounding whitespace is removed
     * @throws ResponseStatusException with status 400 if the secret is blank, or 404 if the target is unknown
     */
    @PutMapping("/admin/secrets/{target}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void setSecret(@PathVariable String target, @RequestBody String secret) {
        if (secret.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "secret must not be blank");
        }
        state.setSecret(target, secret.trim());
    }

    /**
     * Turns the failure switch of the flaky hook on or off.
     *
     * @param fail {@code true} to make the flaky hook answer 500
     */
    @PostMapping("/admin/flaky")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void setFlaky(@RequestParam boolean fail) {
        state.setFailing(fail);
    }
}
