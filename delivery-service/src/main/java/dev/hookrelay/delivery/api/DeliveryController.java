package dev.hookrelay.delivery.api;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import dev.hookrelay.delivery.domain.Delivery;
import dev.hookrelay.delivery.domain.DeliveryRepository;
import dev.hookrelay.delivery.domain.DeliveryStatus;
import dev.hookrelay.delivery.sending.DeliveryAttemptRepository;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * HTTP API for reading deliveries and resending finished ones.
 */
@RestController
public class DeliveryController {

    private static final int MAX_PAGE_SIZE = 100;

    private final DeliveryRepository deliveryRepository;
    private final DeliveryAttemptRepository attemptRepository;

    /**
     * Creates the controller.
     *
     * @param deliveryRepository stores deliveries
     * @param attemptRepository stores the attempt log
     */
    public DeliveryController(DeliveryRepository deliveryRepository, DeliveryAttemptRepository attemptRepository) {
        this.deliveryRepository = deliveryRepository;
        this.attemptRepository = attemptRepository;
    }

    /**
     * Lists deliveries, newest first.
     *
     * @param eventId only deliveries of this event, if given
     * @param customerId only deliveries of this customer, if given and non-blank
     * @param status only deliveries in this state, if given
     * @param page the zero-based page, negative values count as 0
     * @param size the page size, limited to 1 to 100
     * @return the requested page of deliveries without attempts
     */
    @GetMapping("/deliveries")
    public List<DeliveryView> list(@RequestParam(required = false) UUID eventId,
            @RequestParam(required = false) String customerId, @RequestParam(required = false) DeliveryStatus status,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        Specification<Delivery> filter = Specification.unrestricted();
        if (eventId != null) {
            filter = filter.and((root, query, cb) -> cb.equal(root.get("eventId"), eventId));
        }
        if (customerId != null && !customerId.isBlank()) {
            filter = filter.and((root, query, cb) -> cb.equal(root.get("customerId"), customerId));
        }
        if (status != null) {
            filter = filter.and((root, query, cb) -> cb.equal(root.get("status"), status));
        }
        PageRequest pageRequest = PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), MAX_PAGE_SIZE),
                Sort.by(Sort.Direction.DESC, "createdAt", "id"));
        return deliveryRepository.findAll(filter, pageRequest).map(DeliveryView::summary).getContent();
    }

    /**
     * Returns a delivery with its attempts, oldest first.
     *
     * @param id the delivery id
     * @return the delivery
     * @throws ResponseStatusException with status 404 if no such delivery exists
     */
    @GetMapping("/deliveries/{id}")
    public DeliveryView get(@PathVariable UUID id) {
        Delivery delivery = find(id);
        return DeliveryView.detail(delivery,
                attemptRepository.findByDeliveryIdOrderByAttemptedAtAscAttemptNumberAsc(id));
    }

    /**
     * Makes a delivered or dead delivery due again. Earlier attempts stay in the log.
     *
     * @param id the delivery id
     * @return the reset delivery
     * @throws ResponseStatusException with status 404 if no such delivery exists, or 409 if it is still pending
     */
    @PostMapping("/deliveries/{id}/resend")
    @Transactional
    public DeliveryView resend(@PathVariable UUID id) {
        Delivery delivery = find(id);
        try {
            delivery.resend(Instant.now());
        } catch (IllegalStateException e) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, e.getMessage());
        }
        return DeliveryView.summary(delivery);
    }

    private Delivery find(UUID id) {
        return deliveryRepository.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }
}
