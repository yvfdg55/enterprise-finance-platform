CREATE TABLE payment_provider_outbox (
    outbox_id UUID PRIMARY KEY,
    payment_id UUID NOT NULL REFERENCES payment_requests(payment_id) ON DELETE RESTRICT,
    provider_code VARCHAR(64) NOT NULL CHECK (provider_code ~ '^[A-Z][A-Z0-9_.-]{0,63}$'),
    event_type VARCHAR(64) NOT NULL CHECK (event_type ~ '^[A-Z][A-Z0-9_.-]{0,63}$'),
    idempotency_key_hash CHAR(64) NOT NULL UNIQUE CHECK (idempotency_key_hash ~ '^[0-9a-f]{64}$'),
    payload_digest CHAR(64) NOT NULL CHECK (payload_digest ~ '^[0-9a-f]{64}$'),
    status VARCHAR(16) NOT NULL CHECK (status IN ('PENDING', 'CLAIMED', 'SENT', 'FAILED')),
    attempts INTEGER NOT NULL DEFAULT 0 CHECK (attempts >= 0),
    next_attempt_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    last_attempt_at TIMESTAMPTZ,
    sent_at TIMESTAMPTZ,
    failure_code VARCHAR(64) CHECK (failure_code IS NULL OR failure_code ~ '^[A-Z][A-Z0-9_.-]{0,63}$'),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX idx_payment_outbox_pending ON payment_provider_outbox(status, next_attempt_at);
CREATE INDEX idx_payment_outbox_payment ON payment_provider_outbox(payment_id, created_at DESC);

CREATE TABLE payment_provider_inbox (
    inbox_id UUID PRIMARY KEY,
    provider_code VARCHAR(64) NOT NULL CHECK (provider_code ~ '^[A-Z][A-Z0-9_.-]{0,63}$'),
    provider_event_id VARCHAR(128) NOT NULL,
    payment_id UUID REFERENCES payment_requests(payment_id) ON DELETE RESTRICT,
    payload_digest CHAR(64) NOT NULL CHECK (payload_digest ~ '^[0-9a-f]{64}$'),
    status VARCHAR(16) NOT NULL CHECK (status IN ('RECEIVED', 'PROCESSED', 'REJECTED')),
    received_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    processed_at TIMESTAMPTZ,
    rejection_code VARCHAR(64) CHECK (rejection_code IS NULL OR rejection_code ~ '^[A-Z][A-Z0-9_.-]{0,63}$'),
    UNIQUE (provider_code, provider_event_id)
);

CREATE INDEX idx_payment_inbox_payment ON payment_provider_inbox(payment_id, received_at DESC);
