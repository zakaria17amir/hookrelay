-- Subscriptions and the event types each one listens to. Event types are matched exactly.

CREATE TABLE subscriptions (
    id          UUID PRIMARY KEY,
    customer_id VARCHAR(100)  NOT NULL,
    url         VARCHAR(2000) NOT NULL,
    secret      VARCHAR(128)  NOT NULL,
    active      BOOLEAN       NOT NULL DEFAULT TRUE,
    created_at  TIMESTAMPTZ   NOT NULL
);

CREATE INDEX idx_subscriptions_customer_id ON subscriptions (customer_id);

CREATE TABLE subscription_event_types (
    subscription_id UUID         NOT NULL REFERENCES subscriptions (id) ON DELETE CASCADE,
    event_type      VARCHAR(100) NOT NULL,
    PRIMARY KEY (subscription_id, event_type)
);
