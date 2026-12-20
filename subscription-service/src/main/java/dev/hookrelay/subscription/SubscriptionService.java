package dev.hookrelay.subscription;

import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
class SubscriptionService {

    private final SecureRandom random = new SecureRandom();
    private final SubscriptionRepository repository;

    SubscriptionService(SubscriptionRepository repository) {
        this.repository = repository;
    }

    Subscription create(String customerId, String url, Set<String> eventTypes) {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        String secret = "whsec_" + HexFormat.of().formatHex(bytes);
        return repository.save(new Subscription(customerId, url, secret, eventTypes));
    }

    List<Subscription> listByCustomer(String customerId) {
        return repository.findByCustomerId(customerId);
    }

    @Transactional
    void deactivate(UUID id) {
        repository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND))
                .deactivate();
    }
}
