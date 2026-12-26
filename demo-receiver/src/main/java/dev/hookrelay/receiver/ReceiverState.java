package dev.hookrelay.receiver;

import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/**
 * Mutable demo state: the signing secret of each hook and the failure switch of the flaky hook.
 */
@Component
public class ReceiverState {

    private static final Set<String> TARGETS = Set.of("ok", "flaky");

    private final Map<String, String> secrets = new ConcurrentHashMap<>();
    private final AtomicBoolean failing = new AtomicBoolean(true);

    /**
     * Registers the signing secret of a hook.
     *
     * @param target {@code ok} or {@code flaky}
     * @param secret the secret to verify signatures with
     * @throws ResponseStatusException with status 404 if the target is unknown
     */
    public void setSecret(String target, String secret) {
        if (!TARGETS.contains(target)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        secrets.put(target, secret);
    }

    /**
     * Returns the signing secret of a hook.
     *
     * @param target {@code ok} or {@code flaky}
     * @return the secret, or empty if none was registered
     */
    public Optional<String> secret(String target) {
        return Optional.ofNullable(secrets.get(target));
    }

    /**
     * Tells whether the flaky hook currently fails.
     *
     * @return {@code true} while the failure switch is on
     */
    public boolean isFailing() {
        return failing.get();
    }

    /**
     * Turns the failure switch of the flaky hook on or off.
     *
     * @param fail {@code true} to make the flaky hook answer 500
     */
    public void setFailing(boolean fail) {
        failing.set(fail);
    }

    /**
     * Forgets all secrets and turns the failure switch on, as at startup.
     */
    public void reset() {
        secrets.clear();
        failing.set(true);
    }
}
