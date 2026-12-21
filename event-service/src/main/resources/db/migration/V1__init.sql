CREATE TABLE events (
    id              UUID PRIMARY KEY,
    idempotency_key VARCHAR(255) NOT NULL UNIQUE,
    type            VARCHAR(100) NOT NULL,
    customer_id     VARCHAR(100) NOT NULL,
    payload         JSONB        NOT NULL,
    created_at      TIMESTAMPTZ  NOT NULL,
    published_at    TIMESTAMPTZ
);

CREATE INDEX idx_events_unpublished ON events (created_at) WHERE published_at IS NULL;
