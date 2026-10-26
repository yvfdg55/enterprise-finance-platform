INSERT INTO privacy_data_categories(category_code, classification, protected_from_disposition)
VALUES ('PAYMENT_CARD', 'HIGHLY_SENSITIVE', TRUE)
ON CONFLICT (category_code) DO NOTHING;

INSERT INTO identity_permissions(id, code) VALUES
    (md5('permission:cards:issue:own')::uuid, 'cards:issue:own'),
    (md5('permission:cards:issue:any')::uuid, 'cards:issue:any'),
    (md5('permission:cards:read:own')::uuid, 'cards:read:own'),
    (md5('permission:cards:read:any')::uuid, 'cards:read:any'),
    (md5('permission:cards:lifecycle:own')::uuid, 'cards:lifecycle:own'),
    (md5('permission:cards:lifecycle:any')::uuid, 'cards:lifecycle:any')
ON CONFLICT (code) DO NOTHING;

CREATE TABLE payment_cards (
    card_id UUID PRIMARY KEY,
    customer_account_id UUID NOT NULL REFERENCES customer_accounts(account_id) ON DELETE RESTRICT,
    owner_identity_user_id UUID NOT NULL REFERENCES identity_users(id) ON DELETE RESTRICT,
    card_type VARCHAR(16) NOT NULL CHECK (card_type IN ('VIRTUAL')),
    card_reference VARCHAR(96) NOT NULL UNIQUE CHECK (card_reference ~ '^CARD-[A-Z0-9-]{16,}$'),
    last_four CHAR(4) NOT NULL CHECK (last_four ~ '^[0-9]{4}$'),
    currency_code VARCHAR(3) NOT NULL REFERENCES ledger_currency_policies(currency_code) ON DELETE RESTRICT,
    status VARCHAR(16) NOT NULL CHECK (status IN ('ACTIVE', 'FROZEN', 'CANCELLED')),
    idempotency_key_hash CHAR(64) NOT NULL UNIQUE CHECK (idempotency_key_hash ~ '^[0-9a-f]{64}$'),
    request_hash CHAR(64) NOT NULL CHECK (request_hash ~ '^[0-9a-f]{64}$'),
    issued_by_user_id UUID NOT NULL REFERENCES identity_users(id) ON DELETE RESTRICT,
    issued_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    cancelled_at TIMESTAMPTZ,
    CHECK ((status <> 'CANCELLED' AND cancelled_at IS NULL) OR (status = 'CANCELLED' AND cancelled_at IS NOT NULL))
);

CREATE INDEX idx_payment_cards_owner ON payment_cards(owner_identity_user_id, issued_at DESC);
CREATE INDEX idx_payment_cards_account ON payment_cards(customer_account_id, issued_at DESC);
CREATE INDEX idx_payment_cards_status ON payment_cards(status, updated_at DESC);

CREATE TABLE payment_card_lifecycle_events (
    event_id UUID PRIMARY KEY,
    card_id UUID NOT NULL REFERENCES payment_cards(card_id) ON DELETE RESTRICT,
    from_status VARCHAR(16) CHECK (from_status IS NULL OR from_status IN ('ACTIVE', 'FROZEN', 'CANCELLED')),
    to_status VARCHAR(16) NOT NULL CHECK (to_status IN ('ACTIVE', 'FROZEN', 'CANCELLED')),
    reason_code VARCHAR(64) NOT NULL CHECK (reason_code ~ '^[A-Z][A-Z0-9_.-]{0,63}$'),
    actor_user_id UUID NOT NULL REFERENCES identity_users(id) ON DELETE RESTRICT,
    occurred_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX idx_payment_card_events_card ON payment_card_lifecycle_events(card_id, occurred_at DESC);
