-- Deliveries (one per event and subscription, with retry state) and the log of every send attempt.
-- Each delivery copies what sending needs, so sending never depends on another service.

CREATE TABLE deliveries (
    id               UUID PRIMARY KEY,
    event_id         UUID          NOT NULL,
    subscription_id  UUID          NOT NULL,
    customer_id      VARCHAR(100)  NOT NULL,
    event_type       VARCHAR(100)  NOT NULL,
    url              VARCHAR(2000) NOT NULL,
    secret           VARCHAR(255)  NOT NULL,
    payload          JSONB         NOT NULL,
    event_created_at TIMESTAMPTZ   NOT NULL,
    status           VARCHAR(20)   NOT NULL,
    attempt_count    INT           NOT NULL,
    next_attempt_at  TIMESTAMPTZ   NOT NULL,
    created_at       TIMESTAMPTZ   NOT NULL,
    delivered_at     TIMESTAMPTZ,
    UNIQUE (event_id, subscription_id)
);

CREATE INDEX idx_deliveries_due ON deliveries (next_attempt_at) WHERE status = 'PENDING';
CREATE INDEX idx_deliveries_customer_created ON deliveries (customer_id, created_at DESC);
CREATE INDEX idx_deliveries_event ON deliveries (event_id);

CREATE TABLE delivery_attempts (
    id              UUID PRIMARY KEY,
    delivery_id     UUID         NOT NULL REFERENCES deliveries (id),
    attempt_number  INT          NOT NULL,
    attempted_at    TIMESTAMPTZ  NOT NULL,
    response_status INT,
    error           VARCHAR(500),
    duration_ms     BIGINT       NOT NULL
);

CREATE INDEX idx_delivery_attempts_delivery ON delivery_attempts (delivery_id, attempt_number);
